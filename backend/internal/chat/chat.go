// Package chat implements direct messages and private group conversations.
package chat

import (
	"context"
	"errors"
	"math"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

const MaxBodyRunes = 2000
const MaxLocationLabelRunes = 160

var (
	ErrNotFound     = errors.New("conversation not found")
	ErrNotConnected = errors.New("you can only chat with people who share a group with you")
	ErrSelf         = errors.New("you cannot start a chat with yourself")
	ErrEmpty        = errors.New("message cannot be empty")
	ErrTooLong      = errors.New("message is too long (2000 characters max)")
	ErrReaction     = errors.New("unsupported chat reaction")
	ErrLocation     = errors.New("invalid shared location")
)

type Peer struct {
	UserID      uuid.UUID `json:"user_id"`
	Username    string    `json:"username"`
	DisplayName string    `json:"display_name"`
	AvatarColor string    `json:"avatar_color"`
	AvatarURL   string    `json:"avatar_url,omitempty"`
}

type ReplyPreview struct {
	ID          uuid.UUID `json:"id"`
	SenderID    uuid.UUID `json:"sender_id"`
	SenderName  string    `json:"sender_name,omitempty"`
	Body        string    `json:"body"`
	HasLocation bool      `json:"has_location,omitempty"`
}

type SharedLocation struct {
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
	Label     string  `json:"label,omitempty"`
}

type SendInput struct {
	Body      string
	ClientID  string
	ReplyToID *uuid.UUID
	Location  *SharedLocation
}

type Message struct {
	ID                uuid.UUID       `json:"id"`
	ThreadID          uuid.UUID       `json:"thread_id"`
	SenderID          uuid.UUID       `json:"sender_id"`
	Body              string          `json:"body"`
	ClientID          string          `json:"client_id,omitempty"`
	CreatedAt         time.Time       `json:"created_at"`
	SenderName        string          `json:"sender_name,omitempty"`
	SenderAvatarColor string          `json:"sender_avatar_color,omitempty"`
	SenderAvatarURL   string          `json:"sender_avatar_url,omitempty"`
	ReplyToID         *uuid.UUID      `json:"reply_to_id,omitempty"`
	ReplyTo           *ReplyPreview   `json:"reply_to,omitempty"`
	Location          *SharedLocation `json:"location,omitempty"`
	Reactions         []Reaction      `json:"reactions,omitempty"`
}

type Reaction struct {
	UserID uuid.UUID `json:"user_id"`
	Emoji  string    `json:"emoji"`
}

type Thread struct {
	ID             uuid.UUID  `json:"id"`
	GroupID        *uuid.UUID `json:"group_id,omitempty"`
	Muted          bool       `json:"muted"`
	Peer           Peer       `json:"peer"`
	LastMessage    *Message   `json:"last_message,omitempty"`
	UnreadCount    int        `json:"unread_count"`
	PeerLastReadAt *time.Time `json:"peer_last_read_at,omitempty"`
	CanSend        bool       `json:"can_send"`
	UpdatedAt      time.Time  `json:"updated_at"`
}

type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service {
	return &Service{pool: pool}
}

// NormalizeBody trims surrounding whitespace and validates length.
func NormalizeBody(body string) (string, error) {
	body = strings.TrimSpace(strings.ReplaceAll(body, "\r\n", "\n"))
	if body == "" {
		return "", ErrEmpty
	}
	if utf8.RuneCountInString(body) > MaxBodyRunes {
		return "", ErrTooLong
	}
	return body, nil
}

func normalizeLocation(loc *SharedLocation) (*SharedLocation, error) {
	if loc == nil {
		return nil, nil
	}
	if math.IsNaN(loc.Latitude) || math.IsInf(loc.Latitude, 0) || loc.Latitude < -90 || loc.Latitude > 90 ||
		math.IsNaN(loc.Longitude) || math.IsInf(loc.Longitude, 0) || loc.Longitude < -180 || loc.Longitude > 180 {
		return nil, ErrLocation
	}
	label := strings.TrimSpace(strings.ReplaceAll(loc.Label, "\r\n", " "))
	label = strings.ReplaceAll(label, "\n", " ")
	if utf8.RuneCountInString(label) > MaxLocationLabelRunes {
		runes := []rune(label)
		label = string(runes[:MaxLocationLabelRunes])
	}
	return &SharedLocation{Latitude: loc.Latitude, Longitude: loc.Longitude, Label: label}, nil
}

const sharesGroupSQL = `EXISTS (
	SELECT 1 FROM group_members g1
	JOIN group_members g2 ON g2.group_id = g1.group_id
	WHERE g1.user_id = $1 AND g2.user_id = p.id
)`

const canSendSQL = `(c.group_id IS NOT NULL OR (p.is_active AND ` + sharesGroupSQL + `))`

const reactionsSQL = `COALESCE((
	SELECT json_agg(json_build_object('user_id', r.user_id, 'emoji', r.emoji) ORDER BY r.user_id)
	FROM chat_reactions r WHERE r.message_id = m.id
), '[]'::json)`

const threadSelect = `
	SELECT t.id, COALESCE(lm.created_at, t.created_at), c.group_id, c.muted,
	       COALESCE(p.id, g.id), COALESCE(p.username, ''), COALESCE(p.display_name, g.name),
	       COALESCE(p.avatar_color, g.accent_color), p.avatar_updated_at,
	       lm.id, lm.sender_id, lm.body, lm.created_at, lm.sender_name, lm.sender_avatar_color, lm.sender_avatar_updated_at,
	       lm.reply_to_message_id, lm.location_lat, lm.location_lng, lm.location_label, lm.reactions,
	       (SELECT COUNT(*) FROM chat_messages m
	        WHERE m.thread_id = t.id AND m.sender_id <> $1
	          AND m.created_at > GREATEST(c.last_read_at, c.visible_after)),
	       pr.last_read_at, ` + canSendSQL + `
	FROM chat_participants c
	JOIN chat_threads t ON t.id = c.thread_id
	LEFT JOIN users p ON p.id = c.peer_id
	LEFT JOIN groups g ON g.id = c.group_id
	LEFT JOIN LATERAL (
		SELECT m.id, m.sender_id, m.body, m.created_at, u.display_name AS sender_name,
		       u.avatar_color AS sender_avatar_color, u.avatar_updated_at AS sender_avatar_updated_at,
		       m.reply_to_message_id, m.location_lat, m.location_lng, m.location_label,
		       ` + reactionsSQL + ` AS reactions
		FROM chat_messages m JOIN users u ON u.id = m.sender_id
		WHERE m.thread_id = t.id AND m.created_at > c.visible_after
		ORDER BY m.created_at DESC LIMIT 1
	) lm ON TRUE
	LEFT JOIN chat_reads pr ON pr.thread_id = t.id AND pr.user_id = p.id
	WHERE c.user_id = $1`

func scanThread(row pgx.Row) (*Thread, error) {
	var (
		t             Thread
		avatarAt      *time.Time
		lmID          *uuid.UUID
		lmSender      *uuid.UUID
		lmBody        *string
		lmCreated     *time.Time
		lmName        *string
		lmAvatarColor *string
		lmAvatarAt    *time.Time
		lmReplyToID   *uuid.UUID
		lmLocLat      *float64
		lmLocLng      *float64
		lmLocLabel    *string
		reactions     []Reaction
	)
	if err := row.Scan(&t.ID, &t.UpdatedAt, &t.GroupID, &t.Muted,
		&t.Peer.UserID, &t.Peer.Username, &t.Peer.DisplayName, &t.Peer.AvatarColor, &avatarAt,
		&lmID, &lmSender, &lmBody, &lmCreated, &lmName, &lmAvatarColor, &lmAvatarAt,
		&lmReplyToID, &lmLocLat, &lmLocLng, &lmLocLabel, &reactions, &t.UnreadCount, &t.PeerLastReadAt, &t.CanSend); err != nil {
		return nil, err
	}
	t.Peer.AvatarURL = auth.FormatAvatarURL(t.Peer.UserID, avatarAt)
	if lmID != nil {
		color := ""
		if lmAvatarColor != nil {
			color = *lmAvatarColor
		}
		var loc *SharedLocation
		if lmLocLat != nil && lmLocLng != nil {
			label := ""
			if lmLocLabel != nil {
				label = *lmLocLabel
			}
			loc = &SharedLocation{Latitude: *lmLocLat, Longitude: *lmLocLng, Label: label}
		}
		t.LastMessage = &Message{
			ID:                *lmID,
			ThreadID:          t.ID,
			SenderID:          *lmSender,
			Body:              *lmBody,
			CreatedAt:         *lmCreated,
			SenderName:        *lmName,
			SenderAvatarColor: color,
			SenderAvatarURL:   auth.FormatAvatarURL(*lmSender, lmAvatarAt),
			ReplyToID:         lmReplyToID,
			Location:          loc,
			Reactions:         reactions,
		}
	}
	return &t, nil
}

// ListThreads includes empty group chats so any member can start the conversation.
func (s *Service) ListThreads(ctx context.Context, me uuid.UUID) ([]Thread, error) {
	rows, err := s.pool.Query(ctx, threadSelect+`
		AND (c.group_id IS NOT NULL OR t.id IN (
			SELECT d.thread_id FROM chat_participants d
			JOIN chat_threads dt ON dt.id = d.thread_id
			WHERE d.user_id = $1 AND d.group_id IS NULL AND dt.last_message_at > d.visible_after
			ORDER BY dt.last_message_at DESC LIMIT 200
		))
		ORDER BY lm.created_at DESC NULLS LAST, t.created_at DESC
	`, me)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]Thread, 0)
	for rows.Next() {
		t, err := scanThread(rows)
		if err != nil {
			return nil, err
		}
		list = append(list, *t)
	}
	return list, rows.Err()
}

func (s *Service) OpenGroup(ctx context.Context, me, groupID uuid.UUID) (*Thread, error) {
	t, err := scanThread(s.pool.QueryRow(ctx, threadSelect+` AND c.group_id = $2`, me, groupID))
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	return t, err
}

func (s *Service) GetThread(ctx context.Context, me, threadID uuid.UUID) (*Thread, error) {
	t, err := scanThread(s.pool.QueryRow(ctx, threadSelect+` AND t.id = $2`, me, threadID))
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	return t, err
}

// OpenThread returns the conversation with peer, creating it when needed.
func (s *Service) OpenThread(ctx context.Context, me, peer uuid.UUID) (*Thread, error) {
	if me == peer {
		return nil, ErrSelf
	}
	var allowed bool
	err := s.pool.QueryRow(ctx, `
		SELECT p.is_active AND `+sharesGroupSQL+`
		FROM users p WHERE p.id = $2
	`, me, peer).Scan(&allowed)
	if errors.Is(err, pgx.ErrNoRows) || (err == nil && !allowed) {
		return nil, ErrNotConnected
	}
	if err != nil {
		return nil, err
	}
	var id uuid.UUID
	err = s.pool.QueryRow(ctx, `
		INSERT INTO chat_threads (user_a, user_b)
		VALUES (LEAST($1::uuid, $2::uuid), GREATEST($1::uuid, $2::uuid))
		ON CONFLICT (user_a, user_b) DO UPDATE SET user_a = EXCLUDED.user_a
		RETURNING id
	`, me, peer).Scan(&id)
	if err != nil {
		return nil, err
	}
	return s.GetThread(ctx, me, id)
}

const messageColumnsSQL = `
	m.id, m.thread_id, m.sender_id, m.body, COALESCE(m.client_id, ''), m.created_at,
	u.display_name, u.avatar_color, u.avatar_updated_at,
	m.reply_to_message_id, rm.id, rm.sender_id, COALESCE(ru.display_name, ''), COALESCE(rm.body, ''), (rm.location_lat IS NOT NULL),
	m.location_lat, m.location_lng, m.location_label, ` + reactionsSQL

func scanMessage(row pgx.Row) (Message, error) {
	var (
		m          Message
		avatarAt   *time.Time
		rmID       *uuid.UUID
		rmSenderID *uuid.UUID
		rmSender   string
		rmBody     string
		rmHasLoc   bool
		locLat     *float64
		locLng     *float64
		locLabel   *string
	)
	if err := row.Scan(
		&m.ID, &m.ThreadID, &m.SenderID, &m.Body, &m.ClientID, &m.CreatedAt,
		&m.SenderName, &m.SenderAvatarColor, &avatarAt,
		&m.ReplyToID, &rmID, &rmSenderID, &rmSender, &rmBody, &rmHasLoc,
		&locLat, &locLng, &locLabel, &m.Reactions,
	); err != nil {
		return Message{}, err
	}
	m.SenderAvatarURL = auth.FormatAvatarURL(m.SenderID, avatarAt)
	if rmID != nil && rmSenderID != nil {
		m.ReplyTo = &ReplyPreview{
			ID:          *rmID,
			SenderID:    *rmSenderID,
			SenderName:  rmSender,
			Body:        rmBody,
			HasLocation: rmHasLoc,
		}
	}
	if locLat != nil && locLng != nil {
		label := ""
		if locLabel != nil {
			label = *locLabel
		}
		m.Location = &SharedLocation{Latitude: *locLat, Longitude: *locLng, Label: label}
	}
	return m, nil
}

// Messages returns a chronological page. With after set it returns newer
// messages (catch-up); otherwise the newest messages older than before.
func (s *Service) Messages(ctx context.Context, me, threadID uuid.UUID, limit int, before, after *time.Time) ([]Message, error) {
	if limit <= 0 || limit > 200 {
		limit = 60
	}
	const pageSQL = `
		SELECT ` + messageColumnsSQL + `
		FROM chat_messages m
		JOIN users u ON u.id = m.sender_id
		JOIN chat_participants c ON c.thread_id = m.thread_id AND c.user_id = $1
		LEFT JOIN chat_messages rm ON rm.id = m.reply_to_message_id AND rm.thread_id = m.thread_id AND rm.created_at > c.visible_after
		LEFT JOIN users ru ON ru.id = rm.sender_id
		WHERE m.thread_id = $2 AND m.created_at > c.visible_after`
	query := pageSQL + ` AND ($3::timestamptz IS NULL OR m.created_at < $3) ORDER BY m.created_at DESC LIMIT $4`
	cursor := before
	if after != nil {
		query = pageSQL + ` AND m.created_at > $3 ORDER BY m.created_at ASC LIMIT $4`
		cursor = after
	}
	rows, err := s.pool.Query(ctx, query, me, threadID, cursor, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]Message, 0)
	for rows.Next() {
		m, err := scanMessage(rows)
		if err != nil {
			return nil, err
		}
		list = append(list, m)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if after == nil {
		for i, j := 0, len(list)-1; i < j; i, j = i+1, j-1 {
			list[i], list[j] = list[j], list[i]
		}
	}
	return list, nil
}

// Send stores a message. created is false when clientID matched an earlier
// send (a retry), in which case the original message is returned.
func (s *Service) Send(ctx context.Context, me, threadID uuid.UUID, in SendInput) (msg *Message, thread *Thread, created bool, err error) {
	loc, err := normalizeLocation(in.Location)
	if err != nil {
		return nil, nil, false, err
	}
	body := strings.TrimSpace(strings.ReplaceAll(in.Body, "\r\n", "\n"))
	if body == "" && loc == nil {
		return nil, nil, false, ErrEmpty
	}
	if utf8.RuneCountInString(body) > MaxBodyRunes {
		return nil, nil, false, ErrTooLong
	}
	clientID := strings.TrimSpace(in.ClientID)
	if len(clientID) > 64 {
		clientID = clientID[:64]
	}
	thread, err = s.GetThread(ctx, me, threadID)
	if err != nil {
		return nil, nil, false, err
	}
	if !thread.CanSend {
		return nil, nil, false, ErrNotConnected
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var replyPreview *ReplyPreview
	if in.ReplyToID != nil {
		var rp ReplyPreview
		err = tx.QueryRow(ctx, `
			SELECT m.id, m.sender_id, u.display_name, m.body, (m.location_lat IS NOT NULL)
			FROM chat_messages m
			JOIN users u ON u.id = m.sender_id
			JOIN chat_participants c ON c.thread_id = m.thread_id AND c.user_id = $1
			WHERE m.thread_id = $2 AND m.id = $3 AND m.created_at > c.visible_after
		`, me, threadID, *in.ReplyToID).Scan(&rp.ID, &rp.SenderID, &rp.SenderName, &rp.Body, &rp.HasLocation)
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, nil, false, ErrNotFound
		}
		if err != nil {
			return nil, nil, false, err
		}
		replyPreview = &rp
	}

	var clientParam *string
	if clientID != "" {
		clientParam = &clientID
	}
	var locLat, locLng *float64
	var locLabel *string
	if loc != nil {
		locLat = &loc.Latitude
		locLng = &loc.Longitude
		if loc.Label != "" {
			locLabel = &loc.Label
		}
	}
	var m Message
	err = tx.QueryRow(ctx, `
		INSERT INTO chat_messages (thread_id, sender_id, body, client_id, reply_to_message_id, location_lat, location_lng, location_label)
		SELECT thread_id, user_id, $3, $4, $5, $6, $7, $8 FROM chat_participants WHERE thread_id = $1 AND user_id = $2
		ON CONFLICT (thread_id, sender_id, client_id) WHERE client_id IS NOT NULL DO NOTHING
		RETURNING id, thread_id, sender_id, body, COALESCE(client_id, ''), created_at
	`, threadID, me, body, clientParam, in.ReplyToID, locLat, locLng, locLabel).Scan(&m.ID, &m.ThreadID, &m.SenderID, &m.Body, &m.ClientID, &m.CreatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		_ = tx.Rollback(ctx)
		m, err = scanMessage(s.pool.QueryRow(ctx, `
			SELECT `+messageColumnsSQL+`
			FROM chat_messages m
			JOIN users u ON u.id = m.sender_id
			JOIN chat_participants c ON c.thread_id = m.thread_id AND c.user_id = $2
			LEFT JOIN chat_messages rm ON rm.id = m.reply_to_message_id AND rm.thread_id = m.thread_id AND rm.created_at > c.visible_after
			LEFT JOIN users ru ON ru.id = rm.sender_id
			WHERE m.thread_id = $1 AND m.sender_id = $2 AND m.client_id = $3 AND m.created_at > c.visible_after
		`, threadID, me, clientID))
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, nil, false, ErrNotFound
		}
		if err != nil {
			return nil, nil, false, err
		}
		return &m, thread, false, nil
	}
	if err != nil {
		return nil, nil, false, err
	}
	m.ReplyToID = in.ReplyToID
	m.ReplyTo = replyPreview
	m.Location = loc
	if _, err := tx.Exec(ctx, `UPDATE chat_threads SET last_message_at = GREATEST(last_message_at, $2) WHERE id = $1`, threadID, m.CreatedAt); err != nil {
		return nil, nil, false, err
	}
	if _, err := tx.Exec(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at) VALUES ($1, $2, $3)
		ON CONFLICT (thread_id, user_id) DO UPDATE SET last_read_at = GREATEST(chat_reads.last_read_at, EXCLUDED.last_read_at)
	`, threadID, me, m.CreatedAt); err != nil {
		return nil, nil, false, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, nil, false, err
	}
	return &m, thread, true, nil
}

// Recipients excludes the actor. Changes to an old message must not be sent to
// members who joined later or cleared it, even when they are online.
type Recipients struct {
	Alerts []uuid.UUID
	Silent []uuid.UUID
}

func (r Recipients) All() []uuid.UUID {
	return append(r.Alerts, r.Silent...)
}

func (s *Service) Recipients(ctx context.Context, me, threadID uuid.UUID, sentAt *time.Time) (Recipients, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT c.user_id, c.muted
		FROM chat_participants c JOIN users u ON u.id = c.user_id
		WHERE c.thread_id = $1 AND c.user_id <> $2 AND u.is_active
		  AND ($3::timestamptz IS NULL OR $3 > c.visible_after)
	`, threadID, me, sentAt)
	if err != nil {
		return Recipients{}, err
	}
	defer rows.Close()
	var recipients Recipients
	for rows.Next() {
		var id uuid.UUID
		var muted bool
		if err := rows.Scan(&id, &muted); err != nil {
			return Recipients{}, err
		}
		if muted {
			recipients.Silent = append(recipients.Silent, id)
		} else {
			recipients.Alerts = append(recipients.Alerts, id)
		}
	}
	return recipients, rows.Err()
}

func (s *Service) TypingRecipients(ctx context.Context, me, threadID uuid.UUID) ([]uuid.UUID, error) {
	var allowed bool
	err := s.pool.QueryRow(ctx, `
		SELECT `+canSendSQL+` FROM chat_participants c LEFT JOIN users p ON p.id = c.peer_id
		WHERE c.user_id = $1 AND c.thread_id = $2
	`, me, threadID).Scan(&allowed)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if !allowed {
		return nil, ErrNotConnected
	}
	recipients, err := s.Recipients(ctx, me, threadID, nil)
	return recipients.All(), err
}

// MarkRead advances the user's read watermark. Only direct chats have a peer receipt.
func (s *Service) MarkRead(ctx context.Context, me, threadID uuid.UUID) (peer *uuid.UUID, readAt time.Time, err error) {
	err = s.pool.QueryRow(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at)
		SELECT thread_id, user_id, NOW() FROM chat_participants WHERE thread_id = $1 AND user_id = $2
		ON CONFLICT (thread_id, user_id) DO UPDATE SET last_read_at = GREATEST(chat_reads.last_read_at, EXCLUDED.last_read_at)
		RETURNING last_read_at, (SELECT peer_id FROM chat_participants WHERE thread_id = $1 AND user_id = $2)
	`, threadID, me).Scan(&readAt, &peer)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, time.Time{}, ErrNotFound
	}
	return peer, readAt, err
}

// Muting a conversation must not mark any unread messages as read.
func (s *Service) SetMuted(ctx context.Context, me, threadID uuid.UUID, muted bool) error {
	tag, err := s.pool.Exec(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at, muted)
		SELECT thread_id, user_id, 'epoch'::timestamptz, $3 FROM chat_participants
		WHERE thread_id = $1 AND user_id = $2
		ON CONFLICT (thread_id, user_id) DO UPDATE SET muted = EXCLUDED.muted
	`, threadID, me, muted)
	if err == nil && tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return err
}

// SetReaction replaces this user's reaction, or removes it for an empty emoji.
func (s *Service) SetReaction(ctx context.Context, me, threadID, messageID uuid.UUID, emoji string) ([]Reaction, time.Time, error) {
	switch emoji {
	case "", "👍", "❤️", "😂", "😮", "😢", "🙏":
	default:
		return nil, time.Time{}, ErrReaction
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, time.Time{}, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var sentAt time.Time
	var allowed bool
	err = tx.QueryRow(ctx, `
		SELECT m.created_at, `+canSendSQL+`
		FROM chat_messages m
		JOIN chat_participants c ON c.thread_id = m.thread_id AND c.user_id = $1
		LEFT JOIN users p ON p.id = c.peer_id
		WHERE m.thread_id = $2 AND m.id = $3 AND m.created_at > c.visible_after
		FOR UPDATE OF m
	`, me, threadID, messageID).Scan(&sentAt, &allowed)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, time.Time{}, ErrNotFound
	}
	if err != nil {
		return nil, time.Time{}, err
	}
	if !allowed {
		return nil, time.Time{}, ErrNotConnected
	}
	if emoji == "" {
		_, err = tx.Exec(ctx, `DELETE FROM chat_reactions WHERE message_id = $1 AND user_id = $2`, messageID, me)
	} else {
		_, err = tx.Exec(ctx, `
			INSERT INTO chat_reactions (message_id, user_id, emoji) VALUES ($1, $2, $3)
			ON CONFLICT (message_id, user_id) DO UPDATE SET emoji = EXCLUDED.emoji
		`, messageID, me, emoji)
	}
	if err != nil {
		return nil, time.Time{}, err
	}
	var reactions []Reaction
	err = tx.QueryRow(ctx, `SELECT `+reactionsSQL+` FROM chat_messages m WHERE m.id = $1`, messageID).Scan(&reactions)
	if err != nil {
		return nil, time.Time{}, err
	}
	return reactions, sentAt, tx.Commit(ctx)
}

// DeleteMessage removes one of the user's own messages.
func (s *Service) DeleteMessage(ctx context.Context, me, threadID, messageID uuid.UUID) (time.Time, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return time.Time{}, err
	}
	defer func() { _ = tx.Rollback(ctx) }()
	var sentAt time.Time
	err = tx.QueryRow(ctx, `
		DELETE FROM chat_messages m USING chat_participants c
		WHERE m.id = $1 AND m.thread_id = $2 AND m.sender_id = $3
		  AND c.thread_id = m.thread_id AND c.user_id = $3 AND m.created_at > c.visible_after
		RETURNING m.created_at
	`, messageID, threadID, me).Scan(&sentAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return time.Time{}, ErrNotFound
	}
	if err != nil {
		return time.Time{}, err
	}
	if _, err := tx.Exec(ctx, `
		UPDATE chat_threads SET last_message_at = (SELECT MAX(created_at) FROM chat_messages WHERE thread_id = $1)
		WHERE id = $1 AND last_message_at = $2
	`, threadID, sentAt); err != nil {
		return time.Time{}, err
	}
	return sentAt, tx.Commit(ctx)
}

// ClearThread hides earlier messages only for this user. Empty group chats stay listed.
func (s *Service) ClearThread(ctx context.Context, me, threadID uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at, cleared_at)
		SELECT thread_id, user_id, NOW(), NOW() FROM chat_participants WHERE thread_id = $1 AND user_id = $2
		ON CONFLICT (thread_id, user_id) DO UPDATE
		SET cleared_at = NOW(), last_read_at = GREATEST(chat_reads.last_read_at, NOW())
	`, threadID, me)
	if err == nil && tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return err
}

// UnreadTotal counts unread incoming messages across all of the user's threads.
func (s *Service) UnreadTotal(ctx context.Context, me uuid.UUID) (int, error) {
	var n int64
	err := s.pool.QueryRow(ctx, `
		SELECT COUNT(*)
		FROM chat_messages m
		JOIN chat_participants c ON c.thread_id = m.thread_id
		WHERE c.user_id = $1
		  AND m.sender_id <> $1
		  AND m.created_at > GREATEST(c.last_read_at, c.visible_after)
	`, me).Scan(&n)
	return int(n), err
}

// Contacts lists active people who share at least one group with the user.
func (s *Service) Contacts(ctx context.Context, me uuid.UUID) ([]Peer, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT DISTINCT p.id, p.username, p.display_name, p.avatar_color, p.avatar_updated_at
		FROM group_members g1
		JOIN group_members g2 ON g2.group_id = g1.group_id AND g2.user_id <> $1
		JOIN users p ON p.id = g2.user_id AND p.is_active
		WHERE g1.user_id = $1
		ORDER BY p.display_name
	`, me)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]Peer, 0)
	for rows.Next() {
		var (
			p        Peer
			avatarAt *time.Time
		)
		if err := rows.Scan(&p.UserID, &p.Username, &p.DisplayName, &p.AvatarColor, &avatarAt); err != nil {
			return nil, err
		}
		p.AvatarURL = auth.FormatAvatarURL(p.UserID, avatarAt)
		list = append(list, p)
	}
	return list, rows.Err()
}

// SenderProfile loads the public identity of a user for message payloads.
func (s *Service) SenderProfile(ctx context.Context, userID uuid.UUID) (Peer, error) {
	var (
		p        Peer
		avatarAt *time.Time
	)
	err := s.pool.QueryRow(ctx, `
		SELECT id, username, display_name, avatar_color, avatar_updated_at FROM users WHERE id = $1
	`, userID).Scan(&p.UserID, &p.Username, &p.DisplayName, &p.AvatarColor, &avatarAt)
	p.AvatarURL = auth.FormatAvatarURL(p.UserID, avatarAt)
	return p, err
}
