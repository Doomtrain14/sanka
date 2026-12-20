package auth

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strconv"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
)

const settingAuditLogRetentionDays = "audit_log_retention_days"

var ErrUsernameAlreadyChanged = errors.New("username can only be changed once")

type DailyCount struct {
	Date  string `json:"date"`
	Count int    `json:"count"`
}

type AuditLogEntry struct {
	ID            uuid.UUID  `json:"id"`
	ActorUserID   *uuid.UUID `json:"actor_user_id,omitempty"`
	ActorUsername string     `json:"actor_username"`
	Action        string     `json:"action"`
	TargetLabel   string     `json:"target_label,omitempty"`
	Details       string     `json:"details,omitempty"`
	CreatedAt     time.Time  `json:"created_at"`
}

// ChangeUsernameOnce lets a user change their @username exactly once.
func (s *Service) ChangeUsernameOnce(ctx context.Context, userID uuid.UUID, newUsername string) (*User, string, error) {
	clean := strings.TrimSpace(strings.ToLower(newUsername))
	if !usernamePattern.MatchString(clean) {
		return nil, "", fmt.Errorf("%w: username must be 3-32 characters (letters, numbers, _, ., -)", ErrInvalidInput)
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, "", err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var currentUsername string
	var changedAt *time.Time
	err = tx.QueryRow(ctx, `SELECT username, username_changed_at FROM users WHERE id = $1 FOR UPDATE`, userID).Scan(&currentUsername, &changedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, "", ErrNotFound
	}
	if err != nil {
		return nil, "", err
	}
	if changedAt != nil {
		return nil, "", ErrUsernameAlreadyChanged
	}
	if strings.EqualFold(currentUsername, clean) {
		return nil, "", fmt.Errorf("%w: new username must be different from your current username", ErrInvalidInput)
	}

	var user User
	var avatarUpdatedAt *time.Time
	var pwHash string
	var newChangedAt *time.Time
	err = tx.QueryRow(ctx, `
		UPDATE users
		SET username = $2,
		    username_changed_at = NOW(),
		    updated_at = NOW()
		WHERE id = $1 AND username_changed_at IS NULL
		RETURNING id, username, display_name, avatar_color, avatar_updated_at, password_hash, username_changed_at,
		          role, is_active, global_sharing_enabled, sharing_paused_until, created_at
	`, userID, clean).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &avatarUpdatedAt, &pwHash, &newChangedAt,
		&user.Role, &user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err != nil {
		var pgErr *pgconn.PgError
		if errors.As(err, &pgErr) && pgErr.Code == "23505" {
			return nil, "", ErrUsernameTaken
		}
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, "", ErrUsernameAlreadyChanged
		}
		return nil, "", err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, "", err
	}

	user.AvatarURL = FormatAvatarURL(user.ID, avatarUpdatedAt)
	user.HasPassword = pwHash != ""
	user.UsernameChanged = newChangedAt != nil
	return &user, currentUsername, nil
}

// CreateUserAdmin allows an Admin to directly provision a member or admin account.
func (s *Service) CreateUserAdmin(ctx context.Context, username, displayName, password, role string) (*AdminUserView, error) {
	u, d, err := validateUserFields(username, displayName, password)
	if err != nil {
		return nil, err
	}
	r := strings.ToLower(strings.TrimSpace(role))
	if r == "" {
		r = "member"
	}
	if r != "member" && r != "admin" {
		return nil, fmt.Errorf("%w: role must be 'member' or 'admin'", ErrInvalidInput)
	}
	pwHash, err := HashPassword(password)
	if err != nil {
		return nil, err
	}

	var out AdminUserView
	err = s.pool.QueryRow(ctx, `
		INSERT INTO users (username, display_name, avatar_color, password_hash, role, is_bootstrap_admin)
		VALUES ($1, $2, $3, $4, $5, FALSE)
		RETURNING id, username, display_name, avatar_color, role, is_active, created_at
	`, u, d, pickAvatarColor(u), pwHash, r).Scan(
		&out.ID, &out.Username, &out.DisplayName, &out.AvatarColor, &out.Role, &out.IsActive, &out.CreatedAt,
	)
	if err != nil {
		var pgErr *pgconn.PgError
		if errors.As(err, &pgErr) && pgErr.Code == "23505" {
			return nil, ErrUsernameTaken
		}
		return nil, err
	}
	out.HasPassword = true
	out.AuthProviders = []string{"password"}
	out.SubscriptionTier = "free"
	return &out, nil
}

// ResetUserPasswordAdmin resets a user's password and revokes existing refresh tokens.
func (s *Service) ResetUserPasswordAdmin(ctx context.Context, targetUserID uuid.UUID, newPassword string) (string, error) {
	if len(newPassword) < 8 || len(newPassword) > 128 {
		return "", fmt.Errorf("%w: password must be 8-128 characters", ErrInvalidInput)
	}
	pwHash, err := HashPassword(newPassword)
	if err != nil {
		return "", err
	}
	var username string
	err = s.pool.QueryRow(ctx, `
		UPDATE users
		SET password_hash = $2, updated_at = NOW()
		WHERE id = $1
		RETURNING username
	`, targetUserID, pwHash).Scan(&username)
	if errors.Is(err, pgx.ErrNoRows) {
		return "", ErrNotFound
	}
	if err != nil {
		return "", err
	}
	_, _ = s.pool.Exec(ctx, `UPDATE refresh_tokens SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`, targetUserID)
	return username, nil
}

// RecordAuditLog persists a non-location administrative or account lifecycle event.
func (s *Service) RecordAuditLog(ctx context.Context, actorID *uuid.UUID, actorUsername, action, targetLabel, details string) {
	actor := strings.TrimSpace(actorUsername)
	if actor == "" && actorID != nil {
		_ = s.pool.QueryRow(ctx, `SELECT username FROM users WHERE id = $1`, *actorID).Scan(&actor)
	}
	if actor == "" {
		actor = "system"
	}
	_, err := s.pool.Exec(ctx, `
		INSERT INTO admin_audit_logs (actor_user_id, actor_username, action, target_label, details)
		VALUES ($1, $2, $3, $4, $5)
	`, actorID, actor, strings.TrimSpace(action), strings.TrimSpace(targetLabel), strings.TrimSpace(details))
	if err != nil {
		slog.Warn("failed to record admin audit log", "action", action, "error", err)
	}
}

func (s *Service) ListAuditLogs(ctx context.Context, actionFilter string, limit int) ([]AuditLogEntry, error) {
	if limit <= 0 || limit > 500 {
		limit = 150
	}
	filter := strings.TrimSpace(actionFilter)

	var (
		rows pgx.Rows
		err  error
	)
	if filter != "" {
		rows, err = s.pool.Query(ctx, `
			SELECT id, actor_user_id, actor_username, action, target_label, details, created_at
			FROM admin_audit_logs
			WHERE action = $1 OR action LIKE $2
			ORDER BY created_at DESC
			LIMIT $3
		`, filter, filter+".%", limit)
	} else {
		rows, err = s.pool.Query(ctx, `
			SELECT id, actor_user_id, actor_username, action, target_label, details, created_at
			FROM admin_audit_logs
			ORDER BY created_at DESC
			LIMIT $1
		`, limit)
	}
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	entries := make([]AuditLogEntry, 0)
	for rows.Next() {
		var e AuditLogEntry
		if err := rows.Scan(&e.ID, &e.ActorUserID, &e.ActorUsername, &e.Action, &e.TargetLabel, &e.Details, &e.CreatedAt); err != nil {
			return nil, err
		}
		entries = append(entries, e)
	}
	return entries, rows.Err()
}

// ClearAuditLogs deletes all audit logs when olderThanDays <= 0, or logs older than N days otherwise.
func (s *Service) ClearAuditLogs(ctx context.Context, olderThanDays int) (int64, error) {
	if olderThanDays > 0 {
		cutoff := time.Now().UTC().Add(-time.Duration(olderThanDays) * 24 * time.Hour)
		tag, err := s.pool.Exec(ctx, `DELETE FROM admin_audit_logs WHERE created_at < $1`, cutoff)
		if err != nil {
			return 0, err
		}
		return tag.RowsAffected(), nil
	}
	tag, err := s.pool.Exec(ctx, `DELETE FROM admin_audit_logs`)
	if err != nil {
		return 0, err
	}
	return tag.RowsAffected(), nil
}

func (s *Service) GetAuditLogRetentionDays(ctx context.Context) (int, error) {
	var raw string
	err := s.pool.QueryRow(ctx, `SELECT value FROM server_settings WHERE key = $1`, settingAuditLogRetentionDays).Scan(&raw)
	if errors.Is(err, pgx.ErrNoRows) {
		return 30, nil
	}
	if err != nil {
		return 30, err
	}
	n, err := strconv.Atoi(strings.TrimSpace(raw))
	if err != nil || n < 0 {
		return 30, nil
	}
	return n, nil
}

func (s *Service) SetAuditLogRetentionDays(ctx context.Context, days int) error {
	if days < 0 || days > 3650 {
		return fmt.Errorf("%w: audit_log_retention_days must be between 0 (never) and 3650", ErrInvalidInput)
	}
	return s.SetServerSetting(ctx, settingAuditLogRetentionDays, strconv.Itoa(days))
}

func (s *Service) GetAllServerSettings(ctx context.Context) (map[string]string, error) {
	rows, err := s.pool.Query(ctx, `SELECT key, value FROM server_settings`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]string)
	for rows.Next() {
		var k, v string
		if err := rows.Scan(&k, &v); err != nil {
			return nil, err
		}
		out[k] = v
	}
	return out, rows.Err()
}

func (s *Service) SetServerSetting(ctx context.Context, key, value string) error {
	_, err := s.pool.Exec(ctx, `
		INSERT INTO server_settings (key, value, updated_at)
		VALUES ($1, $2, NOW())
		ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = NOW()
	`, key, value)
	return err
}

func (s *Service) StartAuditRetentionWorker(ctx context.Context, interval time.Duration) {
	if interval < time.Minute {
		interval = time.Hour
	}
	go func() {
		sweep := func() {
			days, err := s.GetAuditLogRetentionDays(ctx)
			if err != nil || days <= 0 {
				return
			}
			if deleted, err := s.ClearAuditLogs(ctx, days); err == nil && deleted > 0 {
				slog.Info("auto-cleared expired admin audit logs", "deleted", deleted, "retention_days", days)
			}
		}
		sweep()
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				sweep()
			}
		}
	}()
}

func (s *Service) GetSignups14d(ctx context.Context) ([]DailyCount, error) {
	rows, err := s.pool.Query(ctx, `
		WITH days AS (
			SELECT generate_series(
				date_trunc('day', NOW() AT TIME ZONE 'UTC') - INTERVAL '13 days',
				date_trunc('day', NOW() AT TIME ZONE 'UTC'),
				INTERVAL '1 day'
			) AS day
		)
		SELECT to_char(d.day, 'YYYY-MM-DD') AS dt, COUNT(u.id)::INT
		FROM days d
		LEFT JOIN users u
			ON date_trunc('day', u.created_at AT TIME ZONE 'UTC') = d.day
		GROUP BY d.day
		ORDER BY d.day ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]DailyCount, 0, 14)
	for rows.Next() {
		var dc DailyCount
		if err := rows.Scan(&dc.Date, &dc.Count); err != nil {
			return nil, err
		}
		out = append(out, dc)
	}
	return out, rows.Err()
}
