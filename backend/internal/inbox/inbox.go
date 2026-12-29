// Package inbox stores per-user notifications so nothing is lost while a
// device is offline; live delivery happens through the realtime hub.
package inbox

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var ErrNotFound = errors.New("notification not found")

const (
	TypeGroupInvite      = "group_invite"
	TypeInviteAccepted   = "invite_accepted"
	TypeMemberJoined     = "member_joined"
	TypeRemovedFromGroup = "removed_from_group"
	TypeBubbleAlert      = "bubble_alert"
	TypeBatteryAlert     = "battery_alert"
	TypeInactivityAlert  = "inactivity_alert"
	TypeSpeedAlert       = "speed_alert"
	TypeSOSAlert         = "sos_alert"

	maxTitleLen = 120
	maxBodyLen  = 280
	// Oldest notifications beyond this per-user cap are pruned on insert.
	maxPerUser = 300
)

type Actor struct {
	UserID      uuid.UUID `json:"user_id"`
	DisplayName string    `json:"display_name"`
	AvatarColor string    `json:"avatar_color"`
	AvatarURL   string    `json:"avatar_url,omitempty"`
}

type Notification struct {
	ID        uuid.UUID         `json:"id"`
	Type      string            `json:"type"`
	Title     string            `json:"title"`
	Body      string            `json:"body"`
	Data      map[string]string `json:"data"`
	Actor     *Actor            `json:"actor,omitempty"`
	Read      bool              `json:"read"`
	CreatedAt time.Time         `json:"created_at"`
}

type Input struct {
	UserID  uuid.UUID
	Type    string
	Title   string
	Body    string
	Data    map[string]string
	ActorID *uuid.UUID
}

type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service {
	return &Service{pool: pool}
}

const selectColumns = `
	n.id, n.type, n.title, n.body, n.data::text, n.read_at, n.created_at,
	u.id::text, u.display_name, u.avatar_color, u.avatar_updated_at`

func scanNotification(row pgx.Row) (*Notification, error) {
	var (
		n             Notification
		rawData       string
		readAt        *time.Time
		actorID       *string
		actorName     *string
		actorColor    *string
		actorAvatarAt *time.Time
	)
	if err := row.Scan(&n.ID, &n.Type, &n.Title, &n.Body, &rawData, &readAt, &n.CreatedAt,
		&actorID, &actorName, &actorColor, &actorAvatarAt); err != nil {
		return nil, err
	}
	n.Data = map[string]string{}
	_ = json.Unmarshal([]byte(rawData), &n.Data)
	n.Read = readAt != nil
	if actorID != nil {
		if id, err := uuid.Parse(*actorID); err == nil {
			a := &Actor{UserID: id, AvatarURL: auth.FormatAvatarURL(id, actorAvatarAt)}
			if actorName != nil {
				a.DisplayName = *actorName
			}
			if actorColor != nil {
				a.AvatarColor = *actorColor
			}
			n.Actor = a
		}
	}
	return &n, nil
}

// Truncate collapses whitespace and shortens s to max runes with an ellipsis.
func Truncate(s string, max int) string {
	s = strings.Join(strings.Fields(s), " ")
	if max <= 1 || utf8.RuneCountInString(s) <= max {
		return s
	}
	r := []rune(s)
	return strings.TrimSpace(string(r[:max-1])) + "…"
}

func uuidStrings(ids []uuid.UUID) []string {
	out := make([]string, 0, len(ids))
	for _, id := range ids {
		out = append(out, id.String())
	}
	return out
}

// Create stores a notification for one user and returns it with actor details.
func (s *Service) Create(ctx context.Context, in Input) (*Notification, error) {
	if in.Data == nil {
		in.Data = map[string]string{}
	}
	payload, err := json.Marshal(in.Data)
	if err != nil {
		return nil, err
	}
	row := s.pool.QueryRow(ctx, `
		WITH n AS (
			INSERT INTO notifications (user_id, type, title, body, data, actor_user_id)
			VALUES ($1, $2, $3, $4, ($5::text)::jsonb, $6)
			RETURNING *
		)
		SELECT `+selectColumns+`
		FROM n LEFT JOIN users u ON u.id = n.actor_user_id
	`, in.UserID, in.Type, Truncate(in.Title, maxTitleLen), Truncate(in.Body, maxBodyLen), string(payload), in.ActorID)
	n, err := scanNotification(row)
	if err != nil {
		return nil, err
	}
	_, _ = s.pool.Exec(ctx, `
		DELETE FROM notifications
		WHERE user_id = $1 AND id IN (
			SELECT id FROM notifications WHERE user_id = $1
			ORDER BY created_at DESC OFFSET $2
		)
	`, in.UserID, maxPerUser)
	return n, nil
}

// List returns the newest notifications first; before pages backwards.
func (s *Service) List(ctx context.Context, userID uuid.UUID, limit int, before *time.Time) ([]Notification, error) {
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	rows, err := s.pool.Query(ctx, `
		SELECT `+selectColumns+`
		FROM notifications n
		LEFT JOIN users u ON u.id = n.actor_user_id
		WHERE n.user_id = $1 AND ($2::timestamptz IS NULL OR n.created_at < $2::timestamptz)
		ORDER BY n.created_at DESC
		LIMIT $3
	`, userID, before, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	list := make([]Notification, 0)
	for rows.Next() {
		n, err := scanNotification(rows)
		if err != nil {
			return nil, err
		}
		list = append(list, *n)
	}
	return list, rows.Err()
}

func (s *Service) UnreadCount(ctx context.Context, userID uuid.UUID) (int, error) {
	var n int
	err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM notifications WHERE user_id = $1 AND read_at IS NULL`, userID).Scan(&n)
	return n, err
}

// MarkRead marks the given notifications read, or every unread one when ids is empty.
func (s *Service) MarkRead(ctx context.Context, userID uuid.UUID, ids []uuid.UUID) error {
	if len(ids) == 0 {
		_, err := s.pool.Exec(ctx, `UPDATE notifications SET read_at = NOW() WHERE user_id = $1 AND read_at IS NULL`, userID)
		return err
	}
	_, err := s.pool.Exec(ctx, `
		UPDATE notifications SET read_at = NOW()
		WHERE user_id = $1 AND id = ANY($2::text[]::uuid[]) AND read_at IS NULL
	`, userID, uuidStrings(ids))
	return err
}

func (s *Service) Delete(ctx context.Context, userID, id uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, `DELETE FROM notifications WHERE user_id = $1 AND id = $2`, userID, id)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}

// Clear deletes every notification for the user, or only the read ones.
func (s *Service) Clear(ctx context.Context, userID uuid.UUID, onlyRead bool) (int64, error) {
	q := `DELETE FROM notifications WHERE user_id = $1`
	if onlyRead {
		q += ` AND read_at IS NOT NULL`
	}
	tag, err := s.pool.Exec(ctx, q, userID)
	if err != nil {
		return 0, err
	}
	return tag.RowsAffected(), nil
}

// ResolveGroupInvite records the outcome of an answered invite on its
// notification so the inbox stops offering Accept/Decline.
func (s *Service) ResolveGroupInvite(ctx context.Context, userID, inviteID uuid.UUID, status string) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE notifications
		SET read_at = COALESCE(read_at, NOW()),
		    data = data || jsonb_build_object('status', $3::text)
		WHERE user_id = $1 AND type = $4 AND data->>'invite_id' = $2
	`, userID, inviteID.String(), status, TypeGroupInvite)
	return err
}
