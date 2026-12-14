// Package chat implements private one-to-one messaging between members who
// share at least one group.
package chat

import (
	"context"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

const MaxBodyRunes = 2000

var (
	ErrNotFound     = errors.New("conversation not found")
	ErrNotConnected = errors.New("you can only chat with people who share a group with you")
	ErrSelf         = errors.New("you cannot start a chat with yourself")
	ErrEmpty        = errors.New("message cannot be empty")
	ErrTooLong      = errors.New("message is too long (2000 characters max)")
)

type Peer struct {
	UserID      uuid.UUID `json:"user_id"`
	Username    string    `json:"username"`
	DisplayName string    `json:"display_name"`
	AvatarColor string    `json:"avatar_color"`
	AvatarURL   string    `json:"avatar_url,omitempty"`
}

type Message struct {
	ID        uuid.UUID `json:"id"`
	ThreadID  uuid.UUID `json:"thread_id"`
	SenderID  uuid.UUID `json:"sender_id"`
	Body      string    `json:"body"`
	ClientID  string    `json:"client_id,omitempty"`
	CreatedAt time.Time `json:"created_at"`
}

type Thread struct {
	ID             uuid.UUID  `json:"id"`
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

const sharesGroupSQL = `EXISTS (
	SELECT 1 FROM group_members g1
	JOIN group_members g2 ON g2.group_id = g1.group_id
	WHERE g1.user_id = $1 AND g2.user_id = p.id
)`

const threadSelect = `
	SELECT t.id, COALESCE(t.last_message_at, t.created_at),
	       p.id, p.username, p.display_name, p.avatar_color, p.avatar_updated_at,
	       lm.id::text, lm.sender_id::text, lm.body, lm.created_at,
	       (SELECT COUNT(*) FROM chat_messages m
	        WHERE m.thread_id = t.id AND m.sender_id <> $1
	          AND m.created_at > GREATEST(COALESCE(myr.last_read_at, 'epoch'::timestamptz), COALESCE(myr.cleared_at, 'epoch'::timestamptz))),
	       pr.last_read_at,
	       p.is_active AND ` + sharesGroupSQL + `
	FROM chat_threads t
	JOIN users p ON p.id = CASE WHEN t.user_a = $1 THEN t.user_b ELSE t.user_a END
	LEFT JOIN chat_reads myr ON myr.thread_id = t.id AND myr.user_id = $1
	LEFT JOIN LATERAL (
		SELECT id, sender_id, body, created_at FROM chat_messages
		WHERE thread_id = t.id AND created_at > COALESCE(myr.cleared_at, 'epoch'::timestamptz)
		ORDER BY created_at DESC LIMIT 1
	) lm ON TRUE
	LEFT JOIN chat_reads pr ON pr.thread_id = t.id AND pr.user_id = p.id
	WHERE (t.user_a = $1 OR t.user_b = $1)`

func scanThread(row pgx.Row) (*Thread, error) {
	var (
		t          Thread
		avatarAt   *time.Time
		lmID       *string
		lmSender   *string
		lmBody     *string
		lmCreated  *time.Time
		unread     int64
		peerReadAt *time.Time
	)
	if err := row.Scan(&t.ID, &t.UpdatedAt,
		&t.Peer.UserID, &t.Peer.Username, &t.Peer.DisplayName, &t.Peer.AvatarColor, &avatarAt,
		&lmID, &lmSender, &lmBody, &lmCreated, &unread, &peerReadAt, &t.CanSend); err != nil {
		return nil, err
	}
	t.Peer.AvatarURL = auth.FormatAvatarURL(t.Peer.UserID, avatarAt)
	t.UnreadCount = int(unread)
	t.PeerLastReadAt = peerReadAt
	if lmID != nil && lmSender != nil && lmBody != nil && lmCreated != nil {
		id, err1 := uuid.Parse(*lmID)
		sender, err2 := uuid.Parse(*lmSender)
		if err1 == nil && err2 == nil {
			t.LastMessage = &Message{ID: id, ThreadID: t.ID, SenderID: sender, Body: *lmBody, CreatedAt: *lmCreated}
		}
	}
	return &t, nil
}

// ListThreads returns the user's conversations that contain messages, newest first.
func (s *Service) ListThreads(ctx context.Context, me uuid.UUID) ([]Thread, error) {
	rows, err := s.pool.Query(ctx, threadSelect+`
		AND t.last_message_at IS NOT NULL
		AND (myr.cleared_at IS NULL OR t.last_message_at > myr.cleared_at)
		ORDER BY t.last_message_at DESC
		LIMIT 200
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

// PeerOf returns the other participant of a thread the user belongs to.
func (s *Service) PeerOf(ctx context.Context, me, threadID uuid.UUID) (uuid.UUID, error) {
	var peer uuid.UUID
	err := s.pool.QueryRow(ctx, `
		SELECT CASE WHEN user_a = $1 THEN user_b ELSE user_a END
		FROM chat_threads WHERE id = $2 AND (user_a = $1 OR user_b = $1)
	`, me, threadID).Scan(&peer)
	if errors.Is(err, pgx.ErrNoRows) {
		return uuid.Nil, ErrNotFound
	}
	return peer, err
}

// Messages returns a chronological page. With after set it returns newer
// messages (catch-up); otherwise the newest messages older than before.
// Messages from before the user cleared the conversation are never returned.
func (s *Service) Messages(ctx context.Context, me, threadID uuid.UUID, limit int, before, after *time.Time) ([]Message, error) {
	if _, err := s.PeerOf(ctx, me, threadID); err != nil {
		return nil, err
	}
	floor := time.Unix(0, 0).UTC()
	var clearedAt *time.Time
	_ = s.pool.QueryRow(ctx, `SELECT cleared_at FROM chat_reads WHERE thread_id = $1 AND user_id = $2`, threadID, me).Scan(&clearedAt)
	if clearedAt != nil {
		floor = *clearedAt
	}
	if after != nil && after.Before(floor) {
		after = &floor
	}
	if limit <= 0 || limit > 200 {
		limit = 60
	}
	var (
		rows pgx.Rows
		err  error
	)
	if after != nil {
		rows, err = s.pool.Query(ctx, `
			SELECT id, thread_id, sender_id, body, COALESCE(client_id, ''), created_at
			FROM chat_messages
			WHERE thread_id = $1 AND created_at > $2::timestamptz
			ORDER BY created_at ASC
			LIMIT $3
		`, threadID, *after, limit)
	} else {
		rows, err = s.pool.Query(ctx, `
			SELECT id, thread_id, sender_id, body, COALESCE(client_id, ''), created_at
			FROM chat_messages
			WHERE thread_id = $1 AND ($2::timestamptz IS NULL OR created_at < $2::timestamptz)
			  AND created_at > $4::timestamptz
			ORDER BY created_at DESC
			LIMIT $3
		`, threadID, before, limit, floor)
	}
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]Message, 0)
	for rows.Next() {
		var m Message
		if err := rows.Scan(&m.ID, &m.ThreadID, &m.SenderID, &m.Body, &m.ClientID, &m.CreatedAt); err != nil {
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
func (s *Service) Send(ctx context.Context, me, threadID uuid.UUID, body, clientID string) (msg *Message, peer uuid.UUID, created bool, err error) {
	body, err = NormalizeBody(body)
	if err != nil {
		return nil, uuid.Nil, false, err
	}
	clientID = strings.TrimSpace(clientID)
	if len(clientID) > 64 {
		clientID = clientID[:64]
	}
	peer, err = s.PeerOf(ctx, me, threadID)
	if err != nil {
		return nil, uuid.Nil, false, err
	}
	var allowed bool
	if err := s.pool.QueryRow(ctx, `
		SELECT p.is_active AND `+sharesGroupSQL+` FROM users p WHERE p.id = $2
	`, me, peer).Scan(&allowed); err != nil {
		return nil, uuid.Nil, false, err
	}
	if !allowed {
		return nil, uuid.Nil, false, ErrNotConnected
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, uuid.Nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var clientParam *string
	if clientID != "" {
		clientParam = &clientID
	}
	var m Message
	err = tx.QueryRow(ctx, `
		INSERT INTO chat_messages (thread_id, sender_id, body, client_id)
		VALUES ($1, $2, $3, $4)
		ON CONFLICT (thread_id, sender_id, client_id) WHERE client_id IS NOT NULL DO NOTHING
		RETURNING id, thread_id, sender_id, body, COALESCE(client_id, ''), created_at
	`, threadID, me, body, clientParam).Scan(&m.ID, &m.ThreadID, &m.SenderID, &m.Body, &m.ClientID, &m.CreatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		_ = tx.Rollback(ctx)
		err = s.pool.QueryRow(ctx, `
			SELECT id, thread_id, sender_id, body, COALESCE(client_id, ''), created_at
			FROM chat_messages WHERE thread_id = $1 AND sender_id = $2 AND client_id = $3
		`, threadID, me, clientID).Scan(&m.ID, &m.ThreadID, &m.SenderID, &m.Body, &m.ClientID, &m.CreatedAt)
		if err != nil {
			return nil, uuid.Nil, false, err
		}
		return &m, peer, false, nil
	}
	if err != nil {
		return nil, uuid.Nil, false, err
	}
	if _, err := tx.Exec(ctx, `UPDATE chat_threads SET last_message_at = $2 WHERE id = $1`, threadID, m.CreatedAt); err != nil {
		return nil, uuid.Nil, false, err
	}
	if _, err := tx.Exec(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at) VALUES ($1, $2, $3)
		ON CONFLICT (thread_id, user_id) DO UPDATE SET last_read_at = GREATEST(chat_reads.last_read_at, EXCLUDED.last_read_at)
	`, threadID, me, m.CreatedAt); err != nil {
		return nil, uuid.Nil, false, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, uuid.Nil, false, err
	}
	return &m, peer, true, nil
}

// MarkRead advances the user's read watermark to now.
func (s *Service) MarkRead(ctx context.Context, me, threadID uuid.UUID) (peer uuid.UUID, readAt time.Time, err error) {
	peer, err = s.PeerOf(ctx, me, threadID)
	if err != nil {
		return uuid.Nil, time.Time{}, err
	}
	err = s.pool.QueryRow(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at) VALUES ($1, $2, NOW())
		ON CONFLICT (thread_id, user_id) DO UPDATE SET last_read_at = GREATEST(chat_reads.last_read_at, EXCLUDED.last_read_at)
		RETURNING last_read_at
	`, threadID, me).Scan(&readAt)
	return peer, readAt, err
}

// DeleteMessage removes one of the user's own messages.
func (s *Service) DeleteMessage(ctx context.Context, me, threadID, messageID uuid.UUID) (peer uuid.UUID, err error) {
	peer, err = s.PeerOf(ctx, me, threadID)
	if err != nil {
		return uuid.Nil, err
	}
	tag, err := s.pool.Exec(ctx, `DELETE FROM chat_messages WHERE id = $1 AND thread_id = $2 AND sender_id = $3`, messageID, threadID, me)
	if err != nil {
		return uuid.Nil, err
	}
	if tag.RowsAffected() == 0 {
		return uuid.Nil, ErrNotFound
	}
	_, _ = s.pool.Exec(ctx, `
		UPDATE chat_threads SET last_message_at = (SELECT MAX(created_at) FROM chat_messages WHERE thread_id = $1)
		WHERE id = $1
	`, threadID)
	return peer, nil
}

// ClearThread removes the conversation from the user's own inbox. The other
// participant keeps their copy; a new message brings the thread back with
// only the messages sent after the clear.
func (s *Service) ClearThread(ctx context.Context, me, threadID uuid.UUID) error {
	if _, err := s.PeerOf(ctx, me, threadID); err != nil {
		return err
	}
	_, err := s.pool.Exec(ctx, `
		INSERT INTO chat_reads (thread_id, user_id, last_read_at, cleared_at) VALUES ($1, $2, NOW(), NOW())
		ON CONFLICT (thread_id, user_id) DO UPDATE
		SET cleared_at = NOW(), last_read_at = GREATEST(chat_reads.last_read_at, NOW())
	`, threadID, me)
	return err
}

// UnreadTotal counts unread incoming messages across all of the user's threads.
func (s *Service) UnreadTotal(ctx context.Context, me uuid.UUID) (int, error) {
	var n int64
	err := s.pool.QueryRow(ctx, `
		SELECT COUNT(*)
		FROM chat_messages m
		JOIN chat_threads t ON t.id = m.thread_id
		LEFT JOIN chat_reads r ON r.thread_id = t.id AND r.user_id = $1
		WHERE (t.user_a = $1 OR t.user_b = $1)
		  AND m.sender_id <> $1
		  AND m.created_at > GREATEST(COALESCE(r.last_read_at, 'epoch'::timestamptz), COALESCE(r.cleared_at, 'epoch'::timestamptz))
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
