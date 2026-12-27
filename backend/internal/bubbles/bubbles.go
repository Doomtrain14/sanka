package bubbles

import (
	"context"
	"errors"
	"fmt"
	"math"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var (
	ErrNotFound     = errors.New("bubble not found")
	ErrForbidden    = errors.New("forbidden")
	ErrInvalidInput = errors.New("invalid bubble input")
)

type Bubble struct {
	ID             uuid.UUID   `json:"id"`
	OwnerUserID    uuid.UUID   `json:"owner_user_id"`
	Scope          string      `json:"scope"` // "personal" or "group"
	GroupID        *uuid.UUID  `json:"group_id,omitempty"`
	Name           string      `json:"name"`
	Icon           string      `json:"icon"`
	Color          string      `json:"color"`
	CenterLat      float64     `json:"center_lat"`
	CenterLng      float64     `json:"center_lng"`
	RadiusM        float64     `json:"radius_m"`
	TriggerOnEnter bool        `json:"trigger_on_enter"`
	TriggerOnExit  bool        `json:"trigger_on_exit"`
	CooldownSec    int         `json:"cooldown_sec"`
	IsActive       bool        `json:"is_active"`
	Muted          bool        `json:"muted"`
	WatchedUserIDs []uuid.UUID `json:"watched_user_ids,omitempty"`
	CreatedAt      time.Time   `json:"created_at"`
}

type CreateBubbleInput struct {
	Scope          string      `json:"scope"`
	GroupID        *uuid.UUID  `json:"group_id"`
	Name           string      `json:"name"`
	Icon           string      `json:"icon"`
	Color          string      `json:"color"`
	CenterLat      float64     `json:"center_lat"`
	CenterLng      float64     `json:"center_lng"`
	RadiusM        float64     `json:"radius_m"`
	TriggerOnEnter *bool       `json:"trigger_on_enter"`
	TriggerOnExit  *bool       `json:"trigger_on_exit"`
	CooldownSec    int         `json:"cooldown_sec"`
	WatchedUserIDs []uuid.UUID `json:"watched_user_ids"`
}

type UpdateBubbleInput struct {
	// Scope and GroupID move the bubble between "only me" and a group (owner only).
	Scope          *string     `json:"scope"`
	GroupID        *uuid.UUID  `json:"group_id"`
	Name           *string     `json:"name"`
	Icon           *string     `json:"icon"`
	Color          *string     `json:"color"`
	CenterLat      *float64    `json:"center_lat"`
	CenterLng      *float64    `json:"center_lng"`
	RadiusM        *float64    `json:"radius_m"`
	TriggerOnEnter *bool       `json:"trigger_on_enter"`
	TriggerOnExit  *bool       `json:"trigger_on_exit"`
	CooldownSec    *int        `json:"cooldown_sec"`
	IsActive       *bool       `json:"is_active"`
	WatchedUserIDs []uuid.UUID `json:"watched_user_ids"`
}

type TriggeredAlert struct {
	BubbleID      uuid.UUID   `json:"bubble_id"`
	BubbleName    string      `json:"bubble_name"`
	BubbleIcon    string      `json:"bubble_icon"`
	BubbleColor   string      `json:"bubble_color"`
	BubbleScope   string      `json:"bubble_scope"`
	GroupID       *uuid.UUID  `json:"group_id,omitempty"`
	SubjectUserID uuid.UUID   `json:"subject_user_id"`
	SubjectName   string      `json:"subject_name"`
	EventType     string      `json:"event_type"` // "enter" | "exit"
	Latitude      float64     `json:"latitude"`
	Longitude     float64     `json:"longitude"`
	TriggeredAt   time.Time   `json:"triggered_at"`
	RecipientIDs  []uuid.UUID `json:"-"`
}

type BubbleEventView struct {
	ID            int64     `json:"id"`
	BubbleID      uuid.UUID `json:"bubble_id"`
	BubbleName    string    `json:"bubble_name"`
	BubbleIcon    string    `json:"bubble_icon"`
	BubbleColor   string    `json:"bubble_color"`
	SubjectUserID uuid.UUID `json:"subject_user_id"`
	SubjectName   string    `json:"subject_name"`
	EventType     string    `json:"event_type"`
	Latitude      float64   `json:"latitude"`
	Longitude     float64   `json:"longitude"`
	TriggeredAt   time.Time `json:"triggered_at"`
}

type Service struct {
	pool    *pgxpool.Pool
	privacy *privacy.Service
}

func NewService(pool *pgxpool.Pool, priv *privacy.Service) *Service {
	return &Service{pool: pool, privacy: priv}
}

// EvaluateTransition computes a geofence enter/exit transition with spatial hysteresis
// and temporal cooldown protection to prevent GPS edge-jitter alert spam.
// Returns (nextInside, eventType) where eventType is "enter", "exit", or "".
func EvaluateTransition(
	hasPriorState bool,
	wasInside bool,
	distanceM float64,
	radiusM float64,
	accuracyM float64,
	now time.Time,
	lastTransition *time.Time,
	cooldownSec int,
) (bool, string) {
	exitBuffer := math.Max(15.0, math.Min(accuracyM, 50.0))

	if !hasPriorState {
		return distanceM <= radiusM, ""
	}

	inCooldown := lastTransition != nil && now.Sub(*lastTransition) < time.Duration(cooldownSec)*time.Second

	if !wasInside {
		if distanceM <= radiusM {
			if inCooldown {
				return false, ""
			}
			return true, "enter"
		}
		return false, ""
	}

	// Currently inside: require exceeding radius + hysteresis buffer to confirm exit.
	if distanceM > radiusM+exitBuffer {
		if inCooldown {
			return true, ""
		}
		return false, "exit"
	}
	return true, ""
}

func (s *Service) Create(ctx context.Context, ownerID uuid.UUID, in CreateBubbleInput) (*Bubble, error) {
	scope := strings.ToLower(strings.TrimSpace(in.Scope))
	if scope == "" {
		scope = "personal"
	}
	if scope != "personal" && scope != "group" {
		return nil, fmt.Errorf("%w: scope must be 'personal' or 'group'", ErrInvalidInput)
	}
	if scope == "group" {
		if in.GroupID == nil {
			return nil, fmt.Errorf("%w: group_id required for group bubbles", ErrInvalidInput)
		}
		ok, err := s.privacy.IsGroupMember(ctx, ownerID, *in.GroupID)
		if err != nil {
			return nil, err
		}
		if !ok {
			return nil, ErrForbidden
		}
	} else {
		in.GroupID = nil
	}

	name := strings.TrimSpace(in.Name)
	if len(name) < 1 || len(name) > 64 {
		return nil, fmt.Errorf("%w: name must be 1-64 characters", ErrInvalidInput)
	}
	if in.CenterLat < -90 || in.CenterLat > 90 || in.CenterLng < -180 || in.CenterLng > 180 {
		return nil, fmt.Errorf("%w: invalid coordinates", ErrInvalidInput)
	}
	if in.RadiusM < 50 || in.RadiusM > 10000 {
		return nil, fmt.Errorf("%w: radius must be between 50m and 10000m", ErrInvalidInput)
	}

	icon := strings.TrimSpace(in.Icon)
	if icon == "" {
		icon = "pin"
	}
	color := strings.TrimSpace(in.Color)
	if !strings.HasPrefix(color, "#") || len(color) != 7 {
		color = "#0D9488"
	}
	onEnter := true
	if in.TriggerOnEnter != nil {
		onEnter = *in.TriggerOnEnter
	}
	onExit := true
	if in.TriggerOnExit != nil {
		onExit = *in.TriggerOnExit
	}
	cooldown := in.CooldownSec
	if cooldown < 10 || cooldown > 3600 {
		cooldown = 120
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var b Bubble
	err = tx.QueryRow(ctx, `
		INSERT INTO bubbles (
			owner_user_id, scope, group_id, name, icon, color,
			center, center_lat, center_lng, radius_m,
			trigger_on_enter, trigger_on_exit, cooldown_sec
		) VALUES (
			$1, $2, $3, $4, $5, $6,
			ST_SetSRID(ST_MakePoint($8, $7), 4326)::geography, $7, $8, $9,
			$10, $11, $12
		)
		RETURNING id, owner_user_id, scope, group_id, name, icon, color, center_lat, center_lng, radius_m,
		          trigger_on_enter, trigger_on_exit, cooldown_sec, is_active, created_at
	`, ownerID, scope, in.GroupID, name, icon, color, in.CenterLat, in.CenterLng, in.RadiusM, onEnter, onExit, cooldown).Scan(
		&b.ID, &b.OwnerUserID, &b.Scope, &b.GroupID, &b.Name, &b.Icon, &b.Color,
		&b.CenterLat, &b.CenterLng, &b.RadiusM, &b.TriggerOnEnter, &b.TriggerOnExit,
		&b.CooldownSec, &b.IsActive, &b.CreatedAt,
	)
	if err != nil {
		return nil, err
	}

	if scope == "personal" && len(in.WatchedUserIDs) > 0 {
		for _, targetID := range in.WatchedUserIDs {
			_, _ = tx.Exec(ctx, `
				INSERT INTO personal_bubble_targets (bubble_id, watched_user_id)
				VALUES ($1, $2) ON CONFLICT DO NOTHING
			`, b.ID, targetID)
		}
		b.WatchedUserIDs = in.WatchedUserIDs
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return &b, nil
}

func (s *Service) ListForUser(ctx context.Context, userID uuid.UUID) ([]Bubble, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT
			b.id, b.owner_user_id, b.scope, b.group_id, b.name, b.icon, b.color,
			b.center_lat, b.center_lng, b.radius_m, b.trigger_on_enter, b.trigger_on_exit,
			b.cooldown_sec, b.is_active, COALESCE(sub.muted, FALSE), b.created_at
		FROM bubbles b
		LEFT JOIN bubble_subscriptions sub ON sub.bubble_id = b.id AND sub.subscriber_user_id = $1
		WHERE (b.scope = 'personal' AND b.owner_user_id = $1)
		   OR (b.scope = 'group' AND EXISTS(
		       SELECT 1 FROM group_members gm WHERE gm.group_id = b.group_id AND gm.user_id = $1
		   ))
		ORDER BY b.created_at DESC
	`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	list := make([]Bubble, 0)
	for rows.Next() {
		var b Bubble
		if err := rows.Scan(
			&b.ID, &b.OwnerUserID, &b.Scope, &b.GroupID, &b.Name, &b.Icon, &b.Color,
			&b.CenterLat, &b.CenterLng, &b.RadiusM, &b.TriggerOnEnter, &b.TriggerOnExit,
			&b.CooldownSec, &b.IsActive, &b.Muted, &b.CreatedAt,
		); err != nil {
			return nil, err
		}
		list = append(list, b)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}

	for i := range list {
		if list[i].Scope == "personal" {
			tRows, err := s.pool.Query(ctx, `SELECT watched_user_id FROM personal_bubble_targets WHERE bubble_id = $1`, list[i].ID)
			if err == nil {
				for tRows.Next() {
					var wid uuid.UUID
					if err := tRows.Scan(&wid); err == nil {
						list[i].WatchedUserIDs = append(list[i].WatchedUserIDs, wid)
					}
				}
				tRows.Close()
			}
		}
	}
	return list, nil
}

func (s *Service) Update(ctx context.Context, actorID, bubbleID uuid.UUID, in UpdateBubbleInput) (*Bubble, error) {
	var ownerID uuid.UUID
	var scope string
	var groupID *uuid.UUID
	err := s.pool.QueryRow(ctx, `SELECT owner_user_id, scope, group_id FROM bubbles WHERE id = $1`, bubbleID).Scan(&ownerID, &scope, &groupID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if ownerID != actorID {
		if scope == "group" && groupID != nil {
			var role string
			_ = s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, *groupID, actorID).Scan(&role)
			if role != "owner" && role != "admin" {
				return nil, ErrForbidden
			}
		} else {
			return nil, ErrForbidden
		}
	}

	if in.Scope != nil {
		newScope, newGroup, err := s.resolveSharing(ctx, ownerID, actorID, *in.Scope, in.GroupID)
		if err != nil {
			return nil, err
		}
		if newScope != scope || !sameGroup(newGroup, groupID) {
			if _, err := s.pool.Exec(ctx, `UPDATE bubbles SET scope = $2, group_id = $3, updated_at = NOW() WHERE id = $1`, bubbleID, newScope, newGroup); err != nil {
				return nil, err
			}
			// Watch lists and per-member alert settings belong to the old audience.
			_, _ = s.pool.Exec(ctx, `DELETE FROM personal_bubble_targets WHERE bubble_id = $1`, bubbleID)
			_, _ = s.pool.Exec(ctx, `DELETE FROM bubble_subscriptions WHERE bubble_id = $1 AND subscriber_user_id <> $2`, bubbleID, ownerID)
			scope, groupID = newScope, newGroup
		}
	}

	if in.Name != nil {
		n := strings.TrimSpace(*in.Name)
		if len(n) < 1 || len(n) > 64 {
			return nil, fmt.Errorf("%w: invalid name", ErrInvalidInput)
		}
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET name = $2, updated_at = NOW() WHERE id = $1`, bubbleID, n)
	}
	if in.Icon != nil && strings.TrimSpace(*in.Icon) != "" {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET icon = $2, updated_at = NOW() WHERE id = $1`, bubbleID, strings.TrimSpace(*in.Icon))
	}
	if in.Color != nil && strings.HasPrefix(*in.Color, "#") && len(*in.Color) == 7 {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET color = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.Color)
	}
	if in.CenterLat != nil && in.CenterLng != nil {
		_, _ = s.pool.Exec(ctx, `
			UPDATE bubbles
			SET center_lat = $2, center_lng = $3, center = ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, updated_at = NOW()
			WHERE id = $1
		`, bubbleID, *in.CenterLat, *in.CenterLng)
	}
	if in.RadiusM != nil && *in.RadiusM >= 50 && *in.RadiusM <= 10000 {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET radius_m = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.RadiusM)
	}
	if in.TriggerOnEnter != nil {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET trigger_on_enter = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.TriggerOnEnter)
	}
	if in.TriggerOnExit != nil {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET trigger_on_exit = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.TriggerOnExit)
	}
	if in.CooldownSec != nil && *in.CooldownSec >= 10 && *in.CooldownSec <= 3600 {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET cooldown_sec = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.CooldownSec)
	}
	if in.IsActive != nil {
		_, _ = s.pool.Exec(ctx, `UPDATE bubbles SET is_active = $2, updated_at = NOW() WHERE id = $1`, bubbleID, *in.IsActive)
	}
	if scope == "personal" && in.WatchedUserIDs != nil {
		_, _ = s.pool.Exec(ctx, `DELETE FROM personal_bubble_targets WHERE bubble_id = $1`, bubbleID)
		for _, wid := range in.WatchedUserIDs {
			_, _ = s.pool.Exec(ctx, `INSERT INTO personal_bubble_targets (bubble_id, watched_user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING`, bubbleID, wid)
		}
	}

	all, err := s.ListForUser(ctx, actorID)
	if err != nil {
		return nil, err
	}
	for i := range all {
		if all[i].ID == bubbleID {
			return &all[i], nil
		}
	}
	return nil, ErrNotFound
}

// resolveSharing validates a change of who sees a bubble: only its owner may change it, and only
// to "personal" or to a group the owner belongs to.
func (s *Service) resolveSharing(ctx context.Context, ownerID, actorID uuid.UUID, scope string, groupID *uuid.UUID) (string, *uuid.UUID, error) {
	if ownerID != actorID {
		return "", nil, ErrForbidden
	}
	switch strings.ToLower(strings.TrimSpace(scope)) {
	case "personal":
		return "personal", nil, nil
	case "group":
		if groupID == nil {
			return "", nil, fmt.Errorf("%w: group_id required for group bubbles", ErrInvalidInput)
		}
		ok, err := s.privacy.IsGroupMember(ctx, actorID, *groupID)
		if err != nil {
			return "", nil, err
		}
		if !ok {
			return "", nil, ErrForbidden
		}
		return "group", groupID, nil
	default:
		return "", nil, fmt.Errorf("%w: scope must be 'personal' or 'group'", ErrInvalidInput)
	}
}

func sameGroup(a, b *uuid.UUID) bool {
	if a == nil || b == nil {
		return a == nil && b == nil
	}
	return *a == *b
}

func (s *Service) Delete(ctx context.Context, actorID, bubbleID uuid.UUID) error {
	var ownerID uuid.UUID
	var scope string
	var groupID *uuid.UUID
	err := s.pool.QueryRow(ctx, `SELECT owner_user_id, scope, group_id FROM bubbles WHERE id = $1`, bubbleID).Scan(&ownerID, &scope, &groupID)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if ownerID != actorID {
		if scope == "group" && groupID != nil {
			var role string
			_ = s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, *groupID, actorID).Scan(&role)
			if role != "owner" && role != "admin" {
				return ErrForbidden
			}
		} else {
			return ErrForbidden
		}
	}
	_, err = s.pool.Exec(ctx, `DELETE FROM bubbles WHERE id = $1`, bubbleID)
	return err
}

func (s *Service) UpsertSubscription(ctx context.Context, userID, bubbleID uuid.UUID, notifyEnter, notifyExit, muted bool) error {
	_, err := s.pool.Exec(ctx, `
		INSERT INTO bubble_subscriptions (bubble_id, subscriber_user_id, notify_on_enter, notify_on_exit, muted, updated_at)
		VALUES ($1, $2, $3, $4, $5, NOW())
		ON CONFLICT (bubble_id, subscriber_user_id) DO UPDATE SET
			notify_on_enter = EXCLUDED.notify_on_enter,
			notify_on_exit = EXCLUDED.notify_on_exit,
			muted = EXCLUDED.muted,
			updated_at = NOW()
	`, bubbleID, userID, notifyEnter, notifyExit, muted)
	return err
}

func (s *Service) ListEventsForUser(ctx context.Context, userID uuid.UUID, limit int) ([]BubbleEventView, error) {
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	rows, err := s.pool.Query(ctx, `
		SELECT e.id, e.bubble_id, b.name, b.icon, b.color, e.subject_user_id, u.display_name, e.event_type, e.latitude, e.longitude, e.triggered_at
		FROM bubble_events e
		JOIN bubbles b ON b.id = e.bubble_id
		JOIN users u ON u.id = e.subject_user_id
		WHERE e.recipient_user_id = $1
		ORDER BY e.triggered_at DESC
		LIMIT $2
	`, userID, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	events := make([]BubbleEventView, 0)
	for rows.Next() {
		var ev BubbleEventView
		if err := rows.Scan(&ev.ID, &ev.BubbleID, &ev.BubbleName, &ev.BubbleIcon, &ev.BubbleColor, &ev.SubjectUserID, &ev.SubjectName, &ev.EventType, &ev.Latitude, &ev.Longitude, &ev.TriggeredAt); err != nil {
			return nil, err
		}
		events = append(events, ev)
	}
	return events, rows.Err()
}

// EvaluateLocationUpdate checks all personal & group bubbles eligible to watch subjectID
// (strictly respecting zero-trust privacy & sharing consent) and emits enter/exit alerts.
func (s *Service) EvaluateLocationUpdate(ctx context.Context, subjectID uuid.UUID, lat, lng, accuracyM float64, recordedAt time.Time) ([]TriggeredAlert, error) {
	eligibleViewers, err := s.privacy.EligibleViewersForSubject(ctx, subjectID)
	if err != nil {
		return nil, err
	}

	// Collect other viewers (exclude subject from receiving alerts about self) and sharing group IDs
	viewerIDs := make([]uuid.UUID, 0, len(eligibleViewers))
	groupSet := make(map[uuid.UUID]struct{})
	for vid, gids := range eligibleViewers {
		if vid == subjectID {
			continue
		}
		viewerIDs = append(viewerIDs, vid)
		for _, gid := range gids {
			groupSet[gid] = struct{}{}
		}
	}
	if len(viewerIDs) == 0 {
		return nil, nil
	}
	groupIDs := make([]uuid.UUID, 0, len(groupSet))
	for gid := range groupSet {
		groupIDs = append(groupIDs, gid)
	}

	var subjectName string
	if err := s.pool.QueryRow(ctx, `SELECT display_name FROM users WHERE id = $1`, subjectID).Scan(&subjectName); err != nil {
		return nil, err
	}

	rows, err := s.pool.Query(ctx, `
		SELECT b.id, b.owner_user_id, b.scope, b.group_id, b.name, b.icon, b.color, b.center_lat, b.center_lng, b.radius_m,
		       b.trigger_on_enter, b.trigger_on_exit, b.cooldown_sec,
		       bs.is_inside, bs.last_transition_at
		FROM bubbles b
		LEFT JOIN bubble_states bs ON bs.bubble_id = b.id AND bs.subject_user_id = $1
		WHERE b.is_active = TRUE
		  AND (
		      (b.scope = 'group' AND b.group_id = ANY($2))
		      OR (
		          b.scope = 'personal'
		          AND b.owner_user_id = ANY($3)
		          AND (
		              NOT EXISTS(SELECT 1 FROM personal_bubble_targets t WHERE t.bubble_id = b.id)
		              OR EXISTS(SELECT 1 FROM personal_bubble_targets t WHERE t.bubble_id = b.id AND t.watched_user_id = $1)
		          )
		      )
		  )
	`, subjectID, groupIDs, viewerIDs)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	type candidate struct {
		id, ownerID      uuid.UUID
		scope, name      string
		icon, color      string
		groupID          *uuid.UUID
		centerLat        float64
		centerLng        float64
		radiusM          float64
		onEnter, onExit  bool
		cooldownSec      int
		prevInside       *bool
		lastTransitionAt *time.Time
	}

	candidates := make([]candidate, 0)
	for rows.Next() {
		var c candidate
		if err := rows.Scan(
			&c.id, &c.ownerID, &c.scope, &c.groupID, &c.name, &c.icon, &c.color, &c.centerLat, &c.centerLng, &c.radiusM,
			&c.onEnter, &c.onExit, &c.cooldownSec, &c.prevInside, &c.lastTransitionAt,
		); err != nil {
			return nil, err
		}
		candidates = append(candidates, c)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}

	alerts := make([]TriggeredAlert, 0)
	for _, c := range candidates {
		dist := locations.HaversineMeters(lat, lng, c.centerLat, c.centerLng)
		hasPrior := c.prevInside != nil
		wasInside := hasPrior && *c.prevInside

		nextInside, eventType := EvaluateTransition(hasPrior, wasInside, dist, c.radiusM, accuracyM, recordedAt, c.lastTransitionAt, c.cooldownSec)

		if !hasPrior || eventType != "" {
			var transAt *time.Time
			if eventType != "" {
				transAt = &recordedAt
			} else {
				transAt = c.lastTransitionAt
			}
			_, _ = s.pool.Exec(ctx, `
				INSERT INTO bubble_states (bubble_id, subject_user_id, is_inside, last_transition_at, updated_at)
				VALUES ($1, $2, $3, $4, NOW())
				ON CONFLICT (bubble_id, subject_user_id) DO UPDATE SET
					is_inside = EXCLUDED.is_inside,
					last_transition_at = COALESCE(EXCLUDED.last_transition_at, bubble_states.last_transition_at),
					updated_at = NOW()
			`, c.id, subjectID, nextInside, transAt)
		}

		if eventType == "" {
			continue
		}
		if eventType == "enter" && !c.onEnter {
			continue
		}
		if eventType == "exit" && !c.onExit {
			continue
		}

		recipients := s.resolveRecipients(ctx, c.id, c.scope, c.ownerID, c.groupID, eventType, eligibleViewers, subjectID)
		if len(recipients) == 0 {
			continue
		}

		for _, rID := range recipients {
			_, _ = s.pool.Exec(ctx, `
				INSERT INTO bubble_events (bubble_id, subject_user_id, recipient_user_id, event_type, latitude, longitude, triggered_at)
				VALUES ($1, $2, $3, $4, $5, $6, $7)
			`, c.id, subjectID, rID, eventType, lat, lng, recordedAt)
		}

		alerts = append(alerts, TriggeredAlert{
			BubbleID:      c.id,
			BubbleName:    c.name,
			BubbleIcon:    c.icon,
			BubbleColor:   c.color,
			BubbleScope:   c.scope,
			GroupID:       c.groupID,
			SubjectUserID: subjectID,
			SubjectName:   subjectName,
			EventType:     eventType,
			Latitude:      lat,
			Longitude:     lng,
			TriggeredAt:   recordedAt,
			RecipientIDs:  recipients,
		})
	}
	return alerts, nil
}

// SyncStatesSilent updates bubble_states (inside/outside) for subjectID at (lat, lng)
// without recording bubble_events or emitting alerts. Used when an admin sets or moves
// a fake location so no suspicious simultaneous exit+enter teleport notifications fire.
func (s *Service) SyncStatesSilent(ctx context.Context, subjectID uuid.UUID, lat, lng float64) error {
	eligibleViewers, err := s.privacy.EligibleViewersForSubject(ctx, subjectID)
	if err != nil {
		return err
	}
	viewerIDs := make([]uuid.UUID, 0, len(eligibleViewers))
	groupSet := make(map[uuid.UUID]struct{})
	for vid, gids := range eligibleViewers {
		if vid == subjectID {
			continue
		}
		viewerIDs = append(viewerIDs, vid)
		for _, gid := range gids {
			groupSet[gid] = struct{}{}
		}
	}
	if len(viewerIDs) == 0 {
		return nil
	}
	groupIDs := make([]uuid.UUID, 0, len(groupSet))
	for gid := range groupSet {
		groupIDs = append(groupIDs, gid)
	}

	rows, err := s.pool.Query(ctx, `
		SELECT b.id, b.center_lat, b.center_lng, b.radius_m
		FROM bubbles b
		WHERE b.is_active = TRUE
		  AND (
		      (b.scope = 'group' AND b.group_id = ANY($2))
		      OR (
		          b.scope = 'personal'
		          AND b.owner_user_id = ANY($3)
		          AND (
		              NOT EXISTS(SELECT 1 FROM personal_bubble_targets t WHERE t.bubble_id = b.id)
		              OR EXISTS(SELECT 1 FROM personal_bubble_targets t WHERE t.bubble_id = b.id AND t.watched_user_id = $1)
		          )
		      )
		  )
	`, subjectID, groupIDs, viewerIDs)
	if err != nil {
		return err
	}
	type item struct {
		id                 uuid.UUID
		lat, lng, radiusM  float64
	}
	var items []item
	for rows.Next() {
		var it item
		if err := rows.Scan(&it.id, &it.lat, &it.lng, &it.radiusM); err != nil {
			rows.Close()
			return err
		}
		items = append(items, it)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}

	for _, it := range items {
		inside := locations.HaversineMeters(lat, lng, it.lat, it.lng) <= it.radiusM
		_, _ = s.pool.Exec(ctx, `
			INSERT INTO bubble_states (bubble_id, subject_user_id, is_inside, updated_at)
			VALUES ($1, $2, $3, NOW())
			ON CONFLICT (bubble_id, subject_user_id) DO UPDATE SET
				is_inside = EXCLUDED.is_inside,
				updated_at = NOW()
		`, it.id, subjectID, inside)
	}
	return nil
}

func (s *Service) resolveRecipients(
	ctx context.Context,
	bubbleID uuid.UUID,
	scope string,
	ownerID uuid.UUID,
	groupID *uuid.UUID,
	eventType string,
	eligibleViewers map[uuid.UUID][]uuid.UUID,
	subjectID uuid.UUID,
) []uuid.UUID {
	candidateIDs := make([]uuid.UUID, 0)
	if scope == "personal" {
		if _, ok := eligibleViewers[ownerID]; ok && ownerID != subjectID {
			candidateIDs = append(candidateIDs, ownerID)
		}
	} else if groupID != nil {
		for vid, gids := range eligibleViewers {
			if vid == subjectID {
				continue
			}
			for _, g := range gids {
				if g == *groupID {
					candidateIDs = append(candidateIDs, vid)
					break
				}
			}
		}
	}

	recipients := make([]uuid.UUID, 0, len(candidateIDs))
	for _, cid := range candidateIDs {
		var notifyEnter, notifyExit, muted bool
		err := s.pool.QueryRow(ctx, `
			SELECT notify_on_enter, notify_on_exit, muted
			FROM bubble_subscriptions
			WHERE bubble_id = $1 AND subscriber_user_id = $2
		`, bubbleID, cid).Scan(&notifyEnter, &notifyExit, &muted)
		if errors.Is(err, pgx.ErrNoRows) {
			recipients = append(recipients, cid)
			continue
		}
		if err != nil || muted {
			continue
		}
		if eventType == "enter" && notifyEnter {
			recipients = append(recipients, cid)
		} else if eventType == "exit" && notifyExit {
			recipients = append(recipients, cid)
		}
	}
	return recipients
}
