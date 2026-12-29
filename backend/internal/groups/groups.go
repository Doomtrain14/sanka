package groups

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"regexp"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var (
	ErrNotFound     = errors.New("group not found")
	ErrForbidden    = errors.New("forbidden")
	ErrInvalidInput = errors.New("invalid input")
	ErrAlreadyIn    = errors.New("user is already a member of this group")
	ErrInvalidCode  = errors.New("join code is invalid or expired")
)

// CodeError explains exactly why a join code was rejected; errors.Is(err, ErrInvalidCode) still matches.
type CodeError struct {
	Status  int
	Message string
}

func (e *CodeError) Error() string        { return e.Message }
func (e *CodeError) Is(target error) bool { return target == ErrInvalidCode }

var (
	ErrCodeNotFound = &CodeError{Status: 404, Message: "That join code doesn't exist. Check it for typos or ask the group owner for a new one."}
	ErrCodeExpired  = &CodeError{Status: 410, Message: "This join code has expired. Ask the group owner for a new one."}
	ErrCodeUsedUp   = &CodeError{Status: 409, Message: "This join code has already been used up. Ask the group owner for a new one."}
	ErrCodeRevoked  = &CodeError{Status: 410, Message: "This join code was cancelled by the group owner."}
)

var joinCodePattern = regexp.MustCompile(`GRP[^A-Z0-9]{0,3}([A-Z0-9]{4})[^A-Z0-9]{0,3}([A-Z0-9]{4})`)

// NormalizeJoinCode pulls a GRP-XXXX-XXXX code out of typed input, pasted share text, or a sanka://join link.
func NormalizeJoinCode(raw string) string {
	upper := strings.ToUpper(strings.TrimSpace(raw))
	if m := joinCodePattern.FindStringSubmatch(upper); m != nil {
		return fmt.Sprintf("GRP-%s-%s", m[1], m[2])
	}
	alnum := strings.Map(func(r rune) rune {
		if (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') {
			return r
		}
		return -1
	}, upper)
	if len(alnum) == 8 {
		return fmt.Sprintf("GRP-%s-%s", alnum[:4], alnum[4:])
	}
	return upper
}

type Group struct {
	ID          uuid.UUID `json:"id"`
	Name        string    `json:"name"`
	Icon        string    `json:"icon"`
	AccentColor string    `json:"accent_color"`
	MyRole      string    `json:"my_role"`
	MySharing   bool      `json:"my_sharing_enabled"`
	MemberCount int       `json:"member_count"`
	CreatedAt   time.Time `json:"created_at"`
}

type Member struct {
	UserID         uuid.UUID `json:"user_id"`
	Username       string    `json:"username"`
	DisplayName    string    `json:"display_name"`
	AvatarColor    string    `json:"avatar_color"`
	AvatarURL      string    `json:"avatar_url,omitempty"`
	Role           string    `json:"role"`
	SharingEnabled bool      `json:"sharing_enabled"`
	JoinedAt       time.Time `json:"joined_at"`
	AppVersion     string    `json:"app_version,omitempty"`
}

type GroupDetail struct {
	Group
	Members []Member `json:"members"`
}

type GroupInvite struct {
	ID            uuid.UUID `json:"id"`
	GroupID       uuid.UUID `json:"group_id"`
	GroupName     string    `json:"group_name"`
	GroupIcon     string    `json:"group_icon"`
	GroupColor    string    `json:"group_accent_color"`
	InvitedByName string    `json:"invited_by_name"`
	JoinCode      string    `json:"join_code,omitempty"`
	Status        string    `json:"status"`
	ExpiresAt     time.Time `json:"expires_at"`
	CreatedAt     time.Time `json:"created_at"`
	// TargetUserID is set for direct (username) invites so the invitee can be notified.
	TargetUserID uuid.UUID `json:"-"`
}

type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service {
	return &Service{pool: pool}
}

func randomJoinCode() (string, error) {
	const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	buf := make([]byte, 8)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	out := make([]byte, 8)
	for i, b := range buf {
		out[i] = alphabet[int(b)%len(alphabet)]
	}
	return fmt.Sprintf("GRP-%s-%s", string(out[:4]), string(out[4:])), nil
}

func (s *Service) Create(ctx context.Context, creatorID uuid.UUID, name, icon, accentColor string) (*Group, error) {
	name = strings.TrimSpace(name)
	if len(name) < 1 || len(name) > 64 {
		return nil, fmt.Errorf("%w: group name must be 1-64 characters", ErrInvalidInput)
	}
	icon = strings.TrimSpace(icon)
	if icon == "" {
		icon = "people"
	}
	accentColor = strings.TrimSpace(accentColor)
	if !strings.HasPrefix(accentColor, "#") || len(accentColor) != 7 {
		accentColor = "#0D9488"
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var g Group
	err = tx.QueryRow(ctx, `
		INSERT INTO groups (name, icon, accent_color, created_by)
		VALUES ($1, $2, $3, $4)
		RETURNING id, name, icon, accent_color, created_at
	`, name, icon, accentColor, creatorID).Scan(&g.ID, &g.Name, &g.Icon, &g.AccentColor, &g.CreatedAt)
	if err != nil {
		return nil, err
	}

	if _, err := tx.Exec(ctx, `
		INSERT INTO group_members (group_id, user_id, role, sharing_enabled)
		VALUES ($1, $2, 'owner', TRUE)
	`, g.ID, creatorID); err != nil {
		return nil, err
	}

	if _, err := tx.Exec(ctx, `INSERT INTO chat_threads (group_id) VALUES ($1)`, g.ID); err != nil {
		return nil, err
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	g.MyRole = "owner"
	g.MySharing = true
	g.MemberCount = 1
	return &g, nil
}

func (s *Service) ListForUser(ctx context.Context, userID uuid.UUID) ([]Group, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT g.id, g.name, g.icon, g.accent_color, gm.role, gm.sharing_enabled,
		       (SELECT COUNT(*) FROM group_members m WHERE m.group_id = g.id) AS member_count,
		       g.created_at
		FROM groups g
		JOIN group_members gm ON gm.group_id = g.id AND gm.user_id = $1
		ORDER BY g.created_at DESC
	`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	list := make([]Group, 0)
	for rows.Next() {
		var g Group
		if err := rows.Scan(&g.ID, &g.Name, &g.Icon, &g.AccentColor, &g.MyRole, &g.MySharing, &g.MemberCount, &g.CreatedAt); err != nil {
			return nil, err
		}
		list = append(list, g)
	}
	return list, rows.Err()
}

func (s *Service) GetForMember(ctx context.Context, userID, groupID uuid.UUID) (*GroupDetail, error) {
	var detail GroupDetail
	err := s.pool.QueryRow(ctx, `
		SELECT g.id, g.name, g.icon, g.accent_color, gm.role, gm.sharing_enabled, g.created_at
		FROM groups g
		JOIN group_members gm ON gm.group_id = g.id AND gm.user_id = $1
		WHERE g.id = $2
	`, userID, groupID).Scan(
		&detail.ID, &detail.Name, &detail.Icon, &detail.AccentColor,
		&detail.MyRole, &detail.MySharing, &detail.CreatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}

	rows, err := s.pool.Query(ctx, `
		SELECT u.id, u.username, u.display_name, u.avatar_color, u.avatar_updated_at, gm.role, gm.sharing_enabled, gm.joined_at,
		       COALESCE(d.app_version, '')
		FROM group_members gm
		JOIN users u ON u.id = gm.user_id
		LEFT JOIN device_status d ON d.user_id = u.id
		WHERE gm.group_id = $1 AND u.is_active = TRUE
		ORDER BY CASE gm.role WHEN 'owner' THEN 0 WHEN 'admin' THEN 1 ELSE 2 END, u.display_name ASC
	`, groupID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	detail.Members = make([]Member, 0)
	for rows.Next() {
		var m Member
		var avatarUpdatedAt *time.Time
		if err := rows.Scan(&m.UserID, &m.Username, &m.DisplayName, &m.AvatarColor, &avatarUpdatedAt, &m.Role, &m.SharingEnabled, &m.JoinedAt, &m.AppVersion); err != nil {
			return nil, err
		}
		if avatarUpdatedAt != nil {
			m.AvatarURL = fmt.Sprintf("/api/v1/users/%s/avatar?v=%d", m.UserID.String(), avatarUpdatedAt.Unix())
		}
		detail.Members = append(detail.Members, m)
	}
	detail.MemberCount = len(detail.Members)
	return &detail, rows.Err()
}

func (s *Service) Update(ctx context.Context, userID, groupID uuid.UUID, name, icon, accentColor *string) (*GroupDetail, error) {
	var role string
	err := s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, userID).Scan(&role)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if role != "owner" && role != "admin" {
		return nil, ErrForbidden
	}

	if name != nil {
		n := strings.TrimSpace(*name)
		if len(n) < 1 || len(n) > 64 {
			return nil, fmt.Errorf("%w: group name must be 1-64 characters", ErrInvalidInput)
		}
		if _, err := s.pool.Exec(ctx, `UPDATE groups SET name = $2, updated_at = NOW() WHERE id = $1`, groupID, n); err != nil {
			return nil, err
		}
	}
	if icon != nil && strings.TrimSpace(*icon) != "" {
		if _, err := s.pool.Exec(ctx, `UPDATE groups SET icon = $2, updated_at = NOW() WHERE id = $1`, groupID, strings.TrimSpace(*icon)); err != nil {
			return nil, err
		}
	}
	if accentColor != nil && strings.HasPrefix(*accentColor, "#") && len(*accentColor) == 7 {
		if _, err := s.pool.Exec(ctx, `UPDATE groups SET accent_color = $2, updated_at = NOW() WHERE id = $1`, groupID, *accentColor); err != nil {
			return nil, err
		}
	}
	return s.GetForMember(ctx, userID, groupID)
}

func (s *Service) Delete(ctx context.Context, userID, groupID uuid.UUID) error {
	var role string
	err := s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, userID).Scan(&role)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if role != "owner" {
		return ErrForbidden
	}
	_, err = s.pool.Exec(ctx, `DELETE FROM groups WHERE id = $1`, groupID)
	return err
}

func (s *Service) UpdateMySharing(ctx context.Context, userID, groupID uuid.UUID, sharingEnabled bool) error {
	tag, err := s.pool.Exec(ctx, `
		UPDATE group_members SET sharing_enabled = $3 WHERE group_id = $1 AND user_id = $2
	`, groupID, userID, sharingEnabled)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}

// InviteMember creates either a direct consent-based invite for an exact username
// or an expiring private join code when targetUsername is empty.
func (s *Service) InviteMember(ctx context.Context, inviterID, groupID uuid.UUID, targetUsername string, ttlHours, maxUses int) (*GroupInvite, error) {
	var role string
	err := s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, inviterID).Scan(&role)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	if role != "owner" && role != "admin" {
		return nil, ErrForbidden
	}
	if ttlHours <= 0 || ttlHours > 720 {
		ttlHours = 72
	}
	if maxUses <= 0 || maxUses > 25 {
		maxUses = 1
	}

	expiresAt := time.Now().UTC().Add(time.Duration(ttlHours) * time.Hour)
	targetUsername = strings.TrimSpace(strings.ToLower(targetUsername))

	var inv GroupInvite
	if targetUsername != "" {
		var targetID uuid.UUID
		err := s.pool.QueryRow(ctx, `SELECT id FROM users WHERE LOWER(username) = $1 AND is_active = TRUE`, targetUsername).Scan(&targetID)
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, fmt.Errorf("%w: user not found", ErrNotFound)
		}
		if err != nil {
			return nil, err
		}
		var already bool
		_ = s.pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2)`, groupID, targetID).Scan(&already)
		if already {
			return nil, ErrAlreadyIn
		}
		err = s.pool.QueryRow(ctx, `
			INSERT INTO group_invites (group_id, invited_by, target_user_id, max_uses, expires_at)
			VALUES ($1, $2, $3, 1, $4)
			RETURNING id, group_id, status, expires_at, created_at
		`, groupID, inviterID, targetID, expiresAt).Scan(&inv.ID, &inv.GroupID, &inv.Status, &inv.ExpiresAt, &inv.CreatedAt)
		if err != nil {
			return nil, err
		}
		inv.TargetUserID = targetID
		_ = s.pool.QueryRow(ctx, `
			SELECT g.name, g.icon, g.accent_color, u.display_name
			FROM groups g, users u
			WHERE g.id = $1 AND u.id = $2
		`, groupID, inviterID).Scan(&inv.GroupName, &inv.GroupIcon, &inv.GroupColor, &inv.InvitedByName)
		return &inv, nil
	}

	code, err := randomJoinCode()
	if err != nil {
		return nil, err
	}
	err = s.pool.QueryRow(ctx, `
		INSERT INTO group_invites (group_id, invited_by, join_code, max_uses, expires_at)
		VALUES ($1, $2, $3, $4, $5)
		RETURNING id, group_id, join_code, status, expires_at, created_at
	`, groupID, inviterID, code, maxUses, expiresAt).Scan(&inv.ID, &inv.GroupID, &inv.JoinCode, &inv.Status, &inv.ExpiresAt, &inv.CreatedAt)
	if err != nil {
		return nil, err
	}
	return &inv, nil
}

func (s *Service) ListIncomingInvites(ctx context.Context, userID uuid.UUID) ([]GroupInvite, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT gi.id, gi.group_id, g.name, g.icon, g.accent_color, inviter.display_name, gi.status, gi.expires_at, gi.created_at
		FROM group_invites gi
		JOIN groups g ON g.id = gi.group_id
		JOIN users inviter ON inviter.id = gi.invited_by
		WHERE gi.target_user_id = $1
		  AND gi.status = 'pending'
		  AND gi.expires_at > NOW()
		ORDER BY gi.created_at DESC
	`, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	list := make([]GroupInvite, 0)
	for rows.Next() {
		var inv GroupInvite
		if err := rows.Scan(&inv.ID, &inv.GroupID, &inv.GroupName, &inv.GroupIcon, &inv.GroupColor, &inv.InvitedByName, &inv.Status, &inv.ExpiresAt, &inv.CreatedAt); err != nil {
			return nil, err
		}
		list = append(list, inv)
	}
	return list, rows.Err()
}

// PendingInviteGroupID returns the group ID of a pending invite addressed to userID, if any.
func (s *Service) PendingInviteGroupID(ctx context.Context, userID, inviteID uuid.UUID) (uuid.UUID, bool) {
	var gid uuid.UUID
	if err := s.pool.QueryRow(ctx, `
		SELECT group_id FROM group_invites
		WHERE id = $1 AND target_user_id = $2 AND status = 'pending' AND expires_at > NOW()
	`, inviteID, userID).Scan(&gid); err == nil {
		return gid, true
	}
	return uuid.Nil, false
}

// JoinCodeGroupID resolves a join code to its group ID without consuming a use.
func (s *Service) JoinCodeGroupID(ctx context.Context, code string) (uuid.UUID, bool) {
	clean := NormalizeJoinCode(code)
	if clean == "" {
		return uuid.Nil, false
	}
	var gid uuid.UUID
	if err := s.pool.QueryRow(ctx, `SELECT group_id FROM group_invites WHERE join_code = $1 LIMIT 1`, clean).Scan(&gid); err == nil {
		return gid, true
	}
	return uuid.Nil, false
}

func (s *Service) RespondToInvite(ctx context.Context, userID, inviteID uuid.UUID, accept, initialSharing bool) (*GroupDetail, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	nextStatus := "declined"
	if accept {
		nextStatus = "accepted"
	}

	var groupID uuid.UUID
	err = tx.QueryRow(ctx, `
		UPDATE group_invites
		SET status = $3, use_count = use_count + 1
		WHERE id = $1 AND target_user_id = $2 AND status = 'pending' AND expires_at > NOW()
		RETURNING group_id
	`, inviteID, userID, nextStatus).Scan(&groupID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}

	if accept {
		if _, err := tx.Exec(ctx, `
			INSERT INTO group_members (group_id, user_id, role, sharing_enabled)
			VALUES ($1, $2, 'member', $3)
			ON CONFLICT (group_id, user_id) DO NOTHING
		`, groupID, userID, initialSharing); err != nil {
			return nil, err
		}
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	if !accept {
		return nil, nil
	}
	return s.GetForMember(ctx, userID, groupID)
}

// JoinByCode adds the user to the code's group. joined is false when the user
// was already a member (re-entering a code never consumes a use).
func (s *Service) JoinByCode(ctx context.Context, userID uuid.UUID, code string, initialSharing bool) (*GroupDetail, bool, error) {
	clean := NormalizeJoinCode(code)
	if clean == "" {
		return nil, false, ErrCodeNotFound
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var existingGroupID uuid.UUID
	err = tx.QueryRow(ctx, `
		SELECT gi.group_id
		FROM group_invites gi
		JOIN group_members gm ON gm.group_id = gi.group_id AND gm.user_id = $2
		WHERE gi.join_code = $1
	`, clean, userID).Scan(&existingGroupID)
	if err == nil {
		_ = tx.Rollback(ctx)
		detail, err := s.GetForMember(ctx, userID, existingGroupID)
		return detail, false, err
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, false, err
	}

	var groupID uuid.UUID
	err = tx.QueryRow(ctx, `
		UPDATE group_invites
		SET use_count = use_count + 1,
		    status = CASE WHEN use_count + 1 >= max_uses THEN 'accepted' ELSE status END
		WHERE join_code = $1
		  AND status = 'pending'
		  AND expires_at > NOW()
		  AND use_count < max_uses
		RETURNING group_id
	`, clean).Scan(&groupID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, s.explainRejectedCode(ctx, tx, clean)
	}
	if err != nil {
		return nil, false, err
	}

	if _, err := tx.Exec(ctx, `
		INSERT INTO group_members (group_id, user_id, role, sharing_enabled)
		VALUES ($1, $2, 'member', $3)
		ON CONFLICT (group_id, user_id) DO NOTHING
	`, groupID, userID, initialSharing); err != nil {
		return nil, false, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, false, err
	}
	detail, err := s.GetForMember(ctx, userID, groupID)
	return detail, true, err
}
func (s *Service) explainRejectedCode(ctx context.Context, tx pgx.Tx, code string) error {
	var status string
	var expiresAt time.Time
	var useCount, maxUses int
	err := tx.QueryRow(ctx, `
		SELECT status, expires_at, use_count, max_uses FROM group_invites WHERE join_code = $1
	`, code).Scan(&status, &expiresAt, &useCount, &maxUses)
	switch {
	case errors.Is(err, pgx.ErrNoRows):
		return ErrCodeNotFound
	case err != nil:
		return err
	case status == "revoked":
		return ErrCodeRevoked
	case useCount >= maxUses || status == "accepted":
		return ErrCodeUsedUp
	case !expiresAt.After(time.Now()):
		return ErrCodeExpired
	default:
		return ErrInvalidCode
	}
}

func (s *Service) RemoveMember(ctx context.Context, actorID, groupID, targetUserID uuid.UUID) error {
	var actorRole string
	err := s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, actorID).Scan(&actorRole)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if actorID != targetUserID && actorRole != "owner" && actorRole != "admin" {
		return ErrForbidden
	}

	var targetRole string
	err = s.pool.QueryRow(ctx, `SELECT role FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, targetUserID).Scan(&targetRole)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if targetRole == "owner" && actorID != targetUserID {
		return ErrForbidden
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	if _, err := tx.Exec(ctx, `DELETE FROM group_members WHERE group_id = $1 AND user_id = $2`, groupID, targetUserID); err != nil {
		return err
	}

	if targetRole == "owner" {
		// Promote the earliest remaining member to owner; delete the group if empty.
		var nextOwner uuid.UUID
		err := tx.QueryRow(ctx, `
			SELECT user_id FROM group_members
			WHERE group_id = $1
			ORDER BY joined_at ASC
			LIMIT 1
		`, groupID).Scan(&nextOwner)
		if errors.Is(err, pgx.ErrNoRows) {
			if _, err := tx.Exec(ctx, `DELETE FROM groups WHERE id = $1`, groupID); err != nil {
				return err
			}
		} else if err != nil {
			return err
		} else {
			if _, err := tx.Exec(ctx, `UPDATE group_members SET role = 'owner' WHERE group_id = $1 AND user_id = $2`, groupID, nextOwner); err != nil {
				return err
			}
		}
	}

	return tx.Commit(ctx)
}
