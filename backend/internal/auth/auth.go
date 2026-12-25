package auth

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"strings"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
	"golang.org/x/crypto/argon2"
)

var (
	ErrAlreadyInitialized = errors.New("server is already initialized with an admin")
	ErrRegistrationClosed = errors.New("public registration is disabled on this server")
	ErrInvalidCredentials = errors.New("invalid username or password")
	ErrAccountDisabled    = errors.New("account is disabled")
	ErrInvalidInvite      = errors.New("invite link is invalid, expired, or already used")
	ErrUsernameTaken      = errors.New("username is already taken")
	ErrInvalidInput       = errors.New("invalid input")
	ErrInvalidToken       = errors.New("invalid or expired token")
	ErrNotFound           = errors.New("not found")
)

var usernamePattern = regexp.MustCompile(`^[a-zA-Z0-9_.-]{3,32}$`)

const (
	argonTime    = 2
	argonMemory  = 64 * 1024
	argonThreads = 2
	argonKeyLen  = 32
	saltLen      = 16
)

type User struct {
	ID                   uuid.UUID  `json:"id"`
	Username             string     `json:"username"`
	DisplayName          string     `json:"display_name"`
	AvatarColor          string     `json:"avatar_color"`
	AvatarURL            string     `json:"avatar_url,omitempty"`
	Role                 string     `json:"role"`
	IsActive             bool       `json:"is_active"`
	HasPassword          bool       `json:"has_password"`
	UsernameChanged      bool       `json:"username_changed"`
	GlobalSharingEnabled bool       `json:"global_sharing_enabled"`
	SharingPausedUntil   *time.Time `json:"sharing_paused_until,omitempty"`
	CreatedAt            time.Time  `json:"created_at"`
}

// AdminUserView intentionally exposes ONLY identity, account/session metadata (including
// last sign-in/token refresh), and the installed app version/platform (already visible to
// group members) — zero location, path history, or device telemetry.
type AdminUserView struct {
	ID                    uuid.UUID  `json:"id"`
	Username              string     `json:"username"`
	DisplayName           string     `json:"display_name"`
	AvatarColor           string     `json:"avatar_color"`
	AvatarURL             string     `json:"avatar_url,omitempty"`
	Role                  string     `json:"role"`
	IsActive              bool       `json:"is_active"`
	HasPassword           bool       `json:"has_password"`
	AuthProviders         []string   `json:"auth_providers"`
	SubscriptionTier      string     `json:"subscription_tier"`
	SubscriptionProvider  string     `json:"subscription_provider,omitempty"`
	SubscriptionExpiresAt *time.Time `json:"subscription_expires_at,omitempty"`
	CreatedAt             time.Time  `json:"created_at"`
	LastActiveAt          *time.Time `json:"last_active_at,omitempty"`
	AppVersion            string     `json:"app_version,omitempty"`
	AppPlatform           string     `json:"app_platform,omitempty"`
}

// AdminOverviewStats contains aggregate account/SaaS counts — zero location or device telemetry.
type AdminOverviewStats struct {
	TotalUsers        int          `json:"total_users"`
	ActiveUsers       int          `json:"active_users"`
	DisabledUsers     int          `json:"disabled_users"`
	AdminUsers        int          `json:"admin_users"`
	NewUsers7d        int          `json:"new_users_7d"`
	ProIndividualSubs int          `json:"pro_individual_subs"`
	ProCircleSubs     int          `json:"pro_circle_subs"`
	TotalActiveSubs   int          `json:"total_active_subs"`
	TotalGroups       int          `json:"total_groups"`
	TotalBubbles      int          `json:"total_bubbles"`
	ActiveInvites     int          `json:"active_invites"`
	OAuthAppleUsers   int          `json:"oauth_apple_users"`
	OAuthGoogleUsers  int          `json:"oauth_google_users"`
	PasswordUsers     int          `json:"password_users"`
	Signups14d        []DailyCount `json:"signups_14d"`
}

type AvatarData struct {
	ContentType string
	Data        []byte
	UpdatedAt   time.Time
}

func FormatAvatarURL(userID uuid.UUID, updatedAt *time.Time) string {
	if updatedAt == nil {
		return ""
	}
	return fmt.Sprintf("/api/v1/users/%s/avatar?v=%d", userID.String(), updatedAt.Unix())
}

type Invite struct {
	ID        uuid.UUID  `json:"id"`
	ShortCode string     `json:"short_code"`
	Label     string     `json:"label"`
	MaxUses   int        `json:"max_uses"`
	UseCount  int        `json:"use_count"`
	ExpiresAt time.Time  `json:"expires_at"`
	RevokedAt *time.Time `json:"revoked_at,omitempty"`
	CreatedAt time.Time  `json:"created_at"`
	InviteURL string     `json:"invite_url,omitempty"`
	DeepLink  string     `json:"deep_link,omitempty"`
	Token     string     `json:"token,omitempty"`
}

type InvitePreview struct {
	Valid     bool      `json:"valid"`
	Label     string    `json:"label,omitempty"`
	InvitedBy string    `json:"invited_by,omitempty"`
	ExpiresAt time.Time `json:"expires_at,omitempty"`
	Remaining int       `json:"remaining_uses,omitempty"`
}

type TokenPair struct {
	AccessToken  string    `json:"access_token"`
	RefreshToken string    `json:"refresh_token"`
	ExpiresAt    time.Time `json:"expires_at"`
	User         User      `json:"user"`
}

type Claims struct {
	UserID uuid.UUID
	Role   string
}

type jwtClaims struct {
	Role string `json:"role"`
	jwt.RegisteredClaims
}

type Service struct {
	pool            *pgxpool.Pool
	jwtSecret       []byte
	accessTokenTTL  time.Duration
	refreshTokenTTL time.Duration
	publicBaseURL   string
}

func NewService(pool *pgxpool.Pool, jwtSecret string, accessTTL, refreshTTL time.Duration, publicBaseURL string) *Service {
	return &Service{
		pool:            pool,
		jwtSecret:       []byte(jwtSecret),
		accessTokenTTL:  accessTTL,
		refreshTokenTTL: refreshTTL,
		publicBaseURL:   strings.TrimRight(publicBaseURL, "/"),
	}
}

func HashPassword(password string) (string, error) {
	if len(password) < 8 {
		return "", fmt.Errorf("%w: password must be at least 8 characters", ErrInvalidInput)
	}
	salt := make([]byte, saltLen)
	if _, err := rand.Read(salt); err != nil {
		return "", err
	}
	hash := argon2.IDKey([]byte(password), salt, argonTime, argonMemory, argonThreads, argonKeyLen)
	return fmt.Sprintf("argon2id$%d$%d$%d$%s$%s",
		argonTime, argonMemory, argonThreads,
		base64.RawStdEncoding.EncodeToString(salt),
		base64.RawStdEncoding.EncodeToString(hash),
	), nil
}

func VerifyPassword(password, encoded string) bool {
	parts := strings.Split(encoded, "$")
	if len(parts) != 6 || parts[0] != "argon2id" {
		return false
	}
	var t, m uint32
	var p uint8
	if _, err := fmt.Sscanf(parts[1]+" "+parts[2]+" "+parts[3], "%d %d %d", &t, &m, &p); err != nil {
		return false
	}
	salt, err := base64.RawStdEncoding.DecodeString(parts[4])
	if err != nil {
		return false
	}
	expected, err := base64.RawStdEncoding.DecodeString(parts[5])
	if err != nil {
		return false
	}
	actual := argon2.IDKey([]byte(password), salt, t, m, p, uint32(len(expected)))
	return subtle.ConstantTimeCompare(actual, expected) == 1
}

func HashOpaqueToken(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])
}

func randomURLToken(nBytes int) (string, error) {
	buf := make([]byte, nBytes)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return base64.RawURLEncoding.EncodeToString(buf), nil
}

func randomShortCode() (string, error) {
	const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	buf := make([]byte, 8)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	out := make([]byte, 8)
	for i, b := range buf {
		out[i] = alphabet[int(b)%len(alphabet)]
	}
	return fmt.Sprintf("SNK-%s-%s", string(out[:4]), string(out[4:])), nil
}

func validateUserFields(username, displayName, password string) (string, string, error) {
	u := strings.TrimSpace(strings.ToLower(username))
	d := strings.TrimSpace(displayName)
	if !usernamePattern.MatchString(u) {
		return "", "", fmt.Errorf("%w: username must be 3-32 characters (letters, numbers, _, ., -)", ErrInvalidInput)
	}
	if len(d) < 1 || len(d) > 64 {
		return "", "", fmt.Errorf("%w: display name must be 1-64 characters", ErrInvalidInput)
	}
	if len(password) < 8 || len(password) > 128 {
		return "", "", fmt.Errorf("%w: password must be 8-128 characters", ErrInvalidInput)
	}
	return u, d, nil
}

func pickAvatarColor(seed string) string {
	palette := []string{"#0D9488", "#4F46E5", "#0284C7", "#059669", "#D97706", "#7C3AED", "#E11D48", "#0891B2"}
	h := sha256.Sum256([]byte(seed))
	return palette[int(h[0])%len(palette)]
}

func (s *Service) IsInitialized(ctx context.Context) (bool, error) {
	var exists bool
	err := s.pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM users)`).Scan(&exists)
	return exists, err
}

// BootstrapAdmin atomically registers the very first account as server Admin.
// Once any user exists, this endpoint permanently returns ErrAlreadyInitialized.
func (s *Service) BootstrapAdmin(ctx context.Context, username, displayName, password, deviceID string) (*TokenPair, error) {
	u, d, err := validateUserFields(username, displayName, password)
	if err != nil {
		return nil, err
	}
	pwHash, err := HashPassword(password)
	if err != nil {
		return nil, err
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	// Transaction-scoped advisory lock prevents concurrent first-admin races.
	if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(7265201)`); err != nil {
		return nil, err
	}

	var count int
	if err := tx.QueryRow(ctx, `SELECT COUNT(*) FROM users`).Scan(&count); err != nil {
		return nil, err
	}
	if count > 0 {
		return nil, ErrAlreadyInitialized
	}

	var user User
	err = tx.QueryRow(ctx, `
		INSERT INTO users (username, display_name, avatar_color, password_hash, role, is_bootstrap_admin)
		VALUES ($1, $2, $3, $4, 'admin', TRUE)
		RETURNING id, username, display_name, avatar_color, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
	`, u, d, pickAvatarColor(u), pwHash).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &user.Role,
		&user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err != nil {
		return nil, err
	}
	user.HasPassword = true

	pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return pair, nil
}

func (s *Service) CreateInvite(ctx context.Context, adminID uuid.UUID, label string, ttlHours, maxUses int) (*Invite, error) {
	if ttlHours <= 0 || ttlHours > 720 {
		ttlHours = 72
	}
	if maxUses <= 0 || maxUses > 50 {
		maxUses = 1
	}
	label = strings.TrimSpace(label)
	if len(label) > 80 {
		label = label[:80]
	}

	rawToken, err := randomURLToken(24)
	if err != nil {
		return nil, err
	}
	shortCode, err := randomShortCode()
	if err != nil {
		return nil, err
	}
	expiresAt := time.Now().UTC().Add(time.Duration(ttlHours) * time.Hour)

	var inv Invite
	err = s.pool.QueryRow(ctx, `
		INSERT INTO user_invites (token_hash, short_code, created_by_admin_id, label, max_uses, expires_at)
		VALUES ($1, $2, $3, $4, $5, $6)
		RETURNING id, short_code, label, max_uses, use_count, expires_at, revoked_at, created_at
	`, HashOpaqueToken(rawToken), shortCode, adminID, label, maxUses, expiresAt).Scan(
		&inv.ID, &inv.ShortCode, &inv.Label, &inv.MaxUses, &inv.UseCount, &inv.ExpiresAt, &inv.RevokedAt, &inv.CreatedAt,
	)
	if err != nil {
		return nil, err
	}
	inv.Token = rawToken
	inv.InviteURL = fmt.Sprintf("%s/invite/%s", s.publicBaseURL, rawToken)
	inv.DeepLink = fmt.Sprintf("sanka://invite/%s", rawToken)
	return &inv, nil
}

func (s *Service) ListInvites(ctx context.Context) ([]Invite, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT id, short_code, label, max_uses, use_count, expires_at, revoked_at, created_at
		FROM user_invites
		ORDER BY created_at DESC
		LIMIT 100
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	invites := make([]Invite, 0)
	for rows.Next() {
		var inv Invite
		if err := rows.Scan(&inv.ID, &inv.ShortCode, &inv.Label, &inv.MaxUses, &inv.UseCount, &inv.ExpiresAt, &inv.RevokedAt, &inv.CreatedAt); err != nil {
			return nil, err
		}
		invites = append(invites, inv)
	}
	return invites, rows.Err()
}

func (s *Service) RevokeInvite(ctx context.Context, inviteID uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, `
		UPDATE user_invites SET revoked_at = NOW() WHERE id = $1 AND revoked_at IS NULL
	`, inviteID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}

// DeleteInvite permanently removes a user-creation invite; an active link stops working immediately.
func (s *Service) DeleteInvite(ctx context.Context, inviteID uuid.UUID) error {
	tag, err := s.pool.Exec(ctx, `DELETE FROM user_invites WHERE id = $1`, inviteID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return nil
}

// ClearInvites deletes either only unusable invites (revoked, expired, or fully redeemed) or all of them.
func (s *Service) ClearInvites(ctx context.Context, onlyInactive bool) (int64, error) {
	query := `DELETE FROM user_invites`
	if onlyInactive {
		query += ` WHERE revoked_at IS NOT NULL OR expires_at <= NOW() OR use_count >= max_uses`
	}
	tag, err := s.pool.Exec(ctx, query)
	if err != nil {
		return 0, err
	}
	return tag.RowsAffected(), nil
}

// normalizeInviteInput accepts raw tokens, full invite URLs (https://.../invite/<tok> or sanka://invite/<tok>),
// and hyphenated or unhyphenated short codes (SNK-XXXX-XXXX or SNKXXXXXXXX).
func normalizeInviteInput(raw string) (token string, shortCode string) {
	s := strings.TrimSpace(raw)
	if idx := strings.Index(s, "/invite/"); idx >= 0 {
		s = s[idx+len("/invite/"):]
	} else if strings.HasPrefix(strings.ToLower(s), "sanka://invite/") {
		s = s[len("sanka://invite/"):]
	}
	if q := strings.IndexAny(s, "?#"); q >= 0 {
		s = s[:q]
	}
	s = strings.Trim(s, "/ ")
	token = s

	upper := strings.ToUpper(s)
	alnum := strings.ReplaceAll(upper, "-", "")
	if len(alnum) == 11 && strings.HasPrefix(alnum, "SNK") {
		shortCode = fmt.Sprintf("SNK-%s-%s", alnum[3:7], alnum[7:11])
	} else {
		shortCode = upper
	}
	return token, shortCode
}

func (s *Service) PreviewInvite(ctx context.Context, tokenOrCode string) (*InvitePreview, error) {
	token, shortCode := normalizeInviteInput(tokenOrCode)
	if token == "" {
		return &InvitePreview{Valid: false}, nil
	}
	tokenHash := HashOpaqueToken(token)

	var label, invitedBy string
	var maxUses, useCount int
	var expiresAt time.Time
	var revokedAt *time.Time
	err := s.pool.QueryRow(ctx, `
		SELECT i.label, COALESCE(u.display_name, ''), i.max_uses, i.use_count, i.expires_at, i.revoked_at
		FROM user_invites i
		LEFT JOIN users u ON u.id = i.created_by_admin_id
		WHERE i.token_hash = $1 OR i.short_code = $2
	`, tokenHash, shortCode).Scan(&label, &invitedBy, &maxUses, &useCount, &expiresAt, &revokedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return &InvitePreview{Valid: false}, nil
	}
	if err != nil {
		return nil, err
	}
	if revokedAt != nil || time.Now().UTC().After(expiresAt) || useCount >= maxUses {
		return &InvitePreview{Valid: false}, nil
	}
	return &InvitePreview{
		Valid:     true,
		Label:     label,
		InvitedBy: strings.TrimSpace(invitedBy),
		ExpiresAt: expiresAt,
		Remaining: maxUses - useCount,
	}, nil
}

func (s *Service) RegisterWithInvite(ctx context.Context, tokenOrCode, username, displayName, password, deviceID string) (*TokenPair, error) {
	u, d, err := validateUserFields(username, displayName, password)
	if err != nil {
		return nil, err
	}
	pwHash, err := HashPassword(password)
	if err != nil {
		return nil, err
	}
	token, shortCode := normalizeInviteInput(tokenOrCode)
	if token == "" {
		return nil, ErrInvalidInvite
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var inviteID uuid.UUID
	err = tx.QueryRow(ctx, `
		UPDATE user_invites
		SET use_count = use_count + 1
		WHERE (token_hash = $1 OR short_code = $2)
		  AND revoked_at IS NULL
		  AND expires_at > NOW()
		  AND use_count < max_uses
		RETURNING id
	`, HashOpaqueToken(token), shortCode).Scan(&inviteID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrInvalidInvite
	}
	if err != nil {
		return nil, err
	}

	var user User
	err = tx.QueryRow(ctx, `
		INSERT INTO users (username, display_name, avatar_color, password_hash, role, is_bootstrap_admin)
		VALUES ($1, $2, $3, $4, 'member', FALSE)
		RETURNING id, username, display_name, avatar_color, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
	`, u, d, pickAvatarColor(u), pwHash).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &user.Role,
		&user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err != nil {
		var pgErr *pgconn.PgError
		if errors.As(err, &pgErr) && pgErr.Code == "23505" {
			return nil, ErrUsernameTaken
		}
		return nil, err
	}
	user.HasPassword = true

	pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return pair, nil
}

// RegisterOpen creates a standard member account without an invite token when the server
// runs in cloud/open registration mode.
func (s *Service) RegisterOpen(ctx context.Context, username, displayName, password, deviceID string) (*TokenPair, error) {
	u, d, err := validateUserFields(username, displayName, password)
	if err != nil {
		return nil, err
	}
	pwHash, err := HashPassword(password)
	if err != nil {
		return nil, err
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var user User
	err = tx.QueryRow(ctx, `
		INSERT INTO users (username, display_name, avatar_color, password_hash, role, is_bootstrap_admin)
		VALUES ($1, $2, $3, $4, 'member', FALSE)
		RETURNING id, username, display_name, avatar_color, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
	`, u, d, pickAvatarColor(u), pwHash).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &user.Role,
		&user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err != nil {
		var pgErr *pgconn.PgError
		if errors.As(err, &pgErr) && pgErr.Code == "23505" {
			return nil, ErrUsernameTaken
		}
		return nil, err
	}
	user.HasPassword = true

	pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return pair, nil
}

// DeleteAccount permanently deletes the authenticated user and all associated data after
// confirming their password (or typing "DELETE" for passwordless OAuth-only accounts).
// Groups created by the user are transferred to the next member or removed if empty.
func (s *Service) DeleteAccount(ctx context.Context, userID uuid.UUID, password, confirm string) error {
	var pwHash string
	err := s.pool.QueryRow(ctx, `SELECT password_hash FROM users WHERE id = $1`, userID).Scan(&pwHash)
	if errors.Is(err, pgx.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}
	if pwHash != "" {
		if !VerifyPassword(password, pwHash) {
			return ErrInvalidCredentials
		}
	} else {
		conf := strings.TrimSpace(confirm)
		if conf == "" {
			conf = strings.TrimSpace(password)
		}
		if !strings.EqualFold(conf, "DELETE") {
			return fmt.Errorf("%w: type DELETE to confirm account deletion", ErrInvalidInput)
		}
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	rows, err := tx.Query(ctx, `SELECT id FROM groups WHERE created_by = $1`, userID)
	if err != nil {
		return err
	}
	var ownedGroups []uuid.UUID
	for rows.Next() {
		var gid uuid.UUID
		if err := rows.Scan(&gid); err != nil {
			rows.Close()
			return err
		}
		ownedGroups = append(ownedGroups, gid)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}

	for _, gid := range ownedGroups {
		var successor uuid.UUID
		err := tx.QueryRow(ctx, `
			SELECT user_id FROM group_members
			WHERE group_id = $1 AND user_id <> $2
			ORDER BY CASE role WHEN 'owner' THEN 0 WHEN 'admin' THEN 1 ELSE 2 END, joined_at ASC
			LIMIT 1
		`, gid, userID).Scan(&successor)
		if errors.Is(err, pgx.ErrNoRows) {
			if _, err := tx.Exec(ctx, `DELETE FROM groups WHERE id = $1`, gid); err != nil {
				return err
			}
			continue
		}
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE groups SET created_by = $2, updated_at = NOW() WHERE id = $1`, gid, successor); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE group_members SET role = 'owner' WHERE group_id = $1 AND user_id = $2`, gid, successor); err != nil {
			return err
		}
	}

	tag, err := tx.Exec(ctx, `DELETE FROM users WHERE id = $1`, userID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return tx.Commit(ctx)
}

func (s *Service) Login(ctx context.Context, username, password, deviceID string) (*TokenPair, error) {
	u := strings.TrimSpace(strings.ToLower(username))
	var user User
	var pwHash string
	var avatarUpdatedAt *time.Time
	var usernameChangedAt *time.Time
	err := s.pool.QueryRow(ctx, `
		SELECT id, username, display_name, avatar_color, avatar_updated_at, password_hash, username_changed_at, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
		FROM users
		WHERE LOWER(username) = $1
	`, u).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &avatarUpdatedAt, &pwHash, &usernameChangedAt,
		&user.Role, &user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrInvalidCredentials
	}
	if err != nil {
		return nil, err
	}
	user.AvatarURL = FormatAvatarURL(user.ID, avatarUpdatedAt)
	user.HasPassword = pwHash != ""
	user.UsernameChanged = usernameChangedAt != nil
	if !VerifyPassword(password, pwHash) {
		return nil, ErrInvalidCredentials
	}
	if !user.IsActive {
		return nil, ErrAccountDisabled
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return pair, nil
}

func (s *Service) Refresh(ctx context.Context, rawRefreshToken, deviceID string) (*TokenPair, error) {
	tokenHash := HashOpaqueToken(strings.TrimSpace(rawRefreshToken))
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var userID uuid.UUID
	// Allow a 60-second concurrency/retry grace window so parallel 401 refreshes or a dropped HTTP
	// response on flaky cellular (20s client timeout) never revoke each other and log the user out.
	err = tx.QueryRow(ctx, `
		UPDATE refresh_tokens
		SET revoked_at = COALESCE(revoked_at, NOW())
		WHERE token_hash = $1
		  AND expires_at > NOW()
		  AND (revoked_at IS NULL OR revoked_at > NOW() - INTERVAL '60 seconds')
		RETURNING user_id
	`, tokenHash).Scan(&userID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrInvalidToken
	}
	if err != nil {
		return nil, err
	}

	var user User
	var avatarUpdatedAt *time.Time
	var pwHash string
	var usernameChangedAt *time.Time
	err = tx.QueryRow(ctx, `
		SELECT id, username, display_name, avatar_color, avatar_updated_at, password_hash, username_changed_at, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
		FROM users WHERE id = $1
	`, userID).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &avatarUpdatedAt, &pwHash, &usernameChangedAt, &user.Role,
		&user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err != nil {
		return nil, err
	}
	user.AvatarURL = FormatAvatarURL(user.ID, avatarUpdatedAt)
	user.HasPassword = pwHash != ""
	user.UsernameChanged = usernameChangedAt != nil
	if !user.IsActive {
		return nil, ErrAccountDisabled
	}

	pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
	if err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return pair, nil
}

func (s *Service) Logout(ctx context.Context, rawRefreshToken string) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE refresh_tokens SET revoked_at = NOW() WHERE token_hash = $1 AND revoked_at IS NULL
	`, HashOpaqueToken(strings.TrimSpace(rawRefreshToken)))
	return err
}

func (s *Service) GetUser(ctx context.Context, userID uuid.UUID) (*User, error) {
	var user User
	var avatarUpdatedAt *time.Time
	var pwHash string
	var usernameChangedAt *time.Time
	err := s.pool.QueryRow(ctx, `
		SELECT id, username, display_name, avatar_color, avatar_updated_at, password_hash, username_changed_at, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
		FROM users WHERE id = $1
	`, userID).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &avatarUpdatedAt, &pwHash, &usernameChangedAt, &user.Role,
		&user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	user.AvatarURL = FormatAvatarURL(user.ID, avatarUpdatedAt)
	user.HasPassword = pwHash != ""
	user.UsernameChanged = usernameChangedAt != nil
	return &user, err
}

func (s *Service) UpdateProfile(ctx context.Context, userID uuid.UUID, displayName, avatarColor, newPassword *string) (*User, error) {
	if displayName != nil {
		d := strings.TrimSpace(*displayName)
		if len(d) < 1 || len(d) > 64 {
			return nil, fmt.Errorf("%w: display name must be 1-64 characters", ErrInvalidInput)
		}
		if _, err := s.pool.Exec(ctx, `UPDATE users SET display_name = $2, updated_at = NOW() WHERE id = $1`, userID, d); err != nil {
			return nil, err
		}
	}
	if avatarColor != nil && strings.HasPrefix(*avatarColor, "#") && len(*avatarColor) == 7 {
		if _, err := s.pool.Exec(ctx, `UPDATE users SET avatar_color = $2, updated_at = NOW() WHERE id = $1`, userID, *avatarColor); err != nil {
			return nil, err
		}
	}
	if newPassword != nil && *newPassword != "" {
		pwHash, err := HashPassword(*newPassword)
		if err != nil {
			return nil, err
		}
		if _, err := s.pool.Exec(ctx, `UPDATE users SET password_hash = $2, updated_at = NOW() WHERE id = $1`, userID, pwHash); err != nil {
			return nil, err
		}
	}
	return s.GetUser(ctx, userID)
}

func (s *Service) UpdateGlobalSharing(ctx context.Context, userID uuid.UUID, enabled bool, pauseMinutes *int) (*User, error) {
	var pausedUntil *time.Time
	if pauseMinutes != nil && *pauseMinutes > 0 {
		t := time.Now().UTC().Add(time.Duration(*pauseMinutes) * time.Minute)
		pausedUntil = &t
	}
	_, err := s.pool.Exec(ctx, `
		UPDATE users
		SET global_sharing_enabled = $2,
		    sharing_paused_until = $3,
		    updated_at = NOW()
		WHERE id = $1
	`, userID, enabled, pausedUntil)
	if err != nil {
		return nil, err
	}
	return s.GetUser(ctx, userID)
}

// ListUsersAdmin returns identity-only account rows for the Admin console.
func (s *Service) ListUsersAdmin(ctx context.Context) ([]AdminUserView, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT
			u.id, u.username, u.display_name, u.avatar_color, u.avatar_updated_at,
			u.role, u.is_active, (u.password_hash <> ''), u.created_at,
			COALESCE((
				SELECT ARRAY_AGG(DISTINCT ui.provider ORDER BY ui.provider)
				FROM user_identities ui
				WHERE ui.user_id = u.id
			), ARRAY[]::TEXT[]) AS oauth_providers,
			COALESCE(sub.tier, 'free') AS sub_tier,
			COALESCE(sub.provider, '') AS sub_provider,
			sub.expires_at,
			(
				SELECT MAX(rt.created_at)
				FROM refresh_tokens rt
				WHERE rt.user_id = u.id
			) AS last_active_at,
			COALESCE(dev.app_version, '') AS app_version,
			COALESCE(dev.os_name, '') AS app_platform
		FROM users u
		LEFT JOIN LATERAL (
			SELECT s.tier, s.provider, s.expires_at
			FROM subscriptions s
			WHERE s.user_id = u.id
			  AND s.status IN ('active', 'grace_period')
			  AND (s.expires_at IS NULL OR s.expires_at > NOW())
			ORDER BY CASE s.tier WHEN 'pro_circle' THEN 0 ELSE 1 END, s.expires_at DESC NULLS FIRST
			LIMIT 1
		) sub ON TRUE
		LEFT JOIN device_status dev ON dev.user_id = u.id
		ORDER BY u.created_at DESC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	users := make([]AdminUserView, 0)
	for rows.Next() {
		var u AdminUserView
		var avatarUpdatedAt *time.Time
		var oauthProviders []string
		if err := rows.Scan(
			&u.ID, &u.Username, &u.DisplayName, &u.AvatarColor, &avatarUpdatedAt,
			&u.Role, &u.IsActive, &u.HasPassword, &u.CreatedAt,
			&oauthProviders, &u.SubscriptionTier, &u.SubscriptionProvider, &u.SubscriptionExpiresAt,
			&u.LastActiveAt, &u.AppVersion, &u.AppPlatform,
		); err != nil {
			return nil, err
		}
		u.AvatarURL = FormatAvatarURL(u.ID, avatarUpdatedAt)
		providers := make([]string, 0, len(oauthProviders)+1)
		providers = append(providers, oauthProviders...)
		if u.HasPassword {
			providers = append(providers, "password")
		}
		u.AuthProviders = providers
		users = append(users, u)
	}
	return users, rows.Err()
}

func (s *Service) GetAdminOverviewStats(ctx context.Context) (*AdminOverviewStats, error) {
	var st AdminOverviewStats
	err := s.pool.QueryRow(ctx, `
		SELECT
			(SELECT COUNT(*) FROM users),
			(SELECT COUNT(*) FROM users WHERE is_active = TRUE),
			(SELECT COUNT(*) FROM users WHERE is_active = FALSE),
			(SELECT COUNT(*) FROM users WHERE role = 'admin'),
			(SELECT COUNT(*) FROM users WHERE created_at >= NOW() - INTERVAL '7 days'),
			(SELECT COUNT(DISTINCT user_id) FROM subscriptions WHERE tier = 'pro_individual' AND status IN ('active', 'grace_period') AND (expires_at IS NULL OR expires_at > NOW())),
			(SELECT COUNT(DISTINCT user_id) FROM subscriptions WHERE tier = 'pro_circle' AND status IN ('active', 'grace_period') AND (expires_at IS NULL OR expires_at > NOW())),
			(SELECT COUNT(*) FROM groups),
			(SELECT COUNT(*) FROM bubbles),
			(SELECT COUNT(*) FROM user_invites WHERE revoked_at IS NULL AND expires_at > NOW() AND use_count < max_uses),
			(SELECT COUNT(DISTINCT user_id) FROM user_identities WHERE provider = 'apple'),
			(SELECT COUNT(DISTINCT user_id) FROM user_identities WHERE provider = 'google'),
			(SELECT COUNT(*) FROM users WHERE password_hash <> '')
	`).Scan(
		&st.TotalUsers, &st.ActiveUsers, &st.DisabledUsers, &st.AdminUsers, &st.NewUsers7d,
		&st.ProIndividualSubs, &st.ProCircleSubs,
		&st.TotalGroups, &st.TotalBubbles, &st.ActiveInvites,
		&st.OAuthAppleUsers, &st.OAuthGoogleUsers, &st.PasswordUsers,
	)
	if err != nil {
		return nil, err
	}
	st.TotalActiveSubs = st.ProIndividualSubs + st.ProCircleSubs
	if series, err := s.GetSignups14d(ctx); err == nil {
		st.Signups14d = series
	} else {
		st.Signups14d = []DailyCount{}
	}
	return &st, nil
}

func (s *Service) SetUserActiveAdmin(ctx context.Context, adminID, targetUserID uuid.UUID, isActive bool) (*AdminUserView, error) {
	return s.UpdateUserAdmin(ctx, adminID, targetUserID, &isActive, nil, nil)
}

func (s *Service) UpdateUserAdmin(ctx context.Context, adminID, targetUserID uuid.UUID, isActive *bool, role *string, displayName *string) (*AdminUserView, error) {
	if isActive != nil && adminID == targetUserID && !*isActive {
		return nil, fmt.Errorf("%w: admin cannot deactivate own account", ErrInvalidInput)
	}
	if role != nil {
		r := strings.ToLower(strings.TrimSpace(*role))
		if r != "admin" && r != "member" {
			return nil, fmt.Errorf("%w: role must be 'admin' or 'member'", ErrInvalidInput)
		}
		if adminID == targetUserID && r != "admin" {
			return nil, fmt.Errorf("%w: admin cannot demote own account", ErrInvalidInput)
		}
		*role = r
	}
	if displayName != nil {
		d := strings.TrimSpace(*displayName)
		if len(d) < 1 || len(d) > 64 {
			return nil, fmt.Errorf("%w: display name must be 1-64 characters", ErrInvalidInput)
		}
		*displayName = d
	}

	var u AdminUserView
	var avatarUpdatedAt *time.Time
	err := s.pool.QueryRow(ctx, `
		UPDATE users
		SET is_active    = COALESCE($2, is_active),
		    role         = COALESCE($3, role),
		    display_name = COALESCE($4, display_name),
		    updated_at   = NOW()
		WHERE id = $1
		RETURNING id, username, display_name, avatar_color, avatar_updated_at, role, is_active, (password_hash <> ''), created_at
	`, targetUserID, isActive, role, displayName).Scan(
		&u.ID, &u.Username, &u.DisplayName, &u.AvatarColor, &avatarUpdatedAt, &u.Role, &u.IsActive, &u.HasPassword, &u.CreatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	u.AvatarURL = FormatAvatarURL(u.ID, avatarUpdatedAt)
	if isActive != nil && !*isActive {
		_, _ = s.pool.Exec(ctx, `UPDATE refresh_tokens SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`, targetUserID)
	}
	return &u, nil
}

// DeleteUserAdmin permanently deletes a user account (admin cannot delete themselves).
func (s *Service) DeleteUserAdmin(ctx context.Context, adminID, targetUserID uuid.UUID) error {
	if adminID == targetUserID {
		return fmt.Errorf("%w: admin cannot delete own account from admin panel", ErrInvalidInput)
	}
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	rows, err := tx.Query(ctx, `SELECT id FROM groups WHERE created_by = $1`, targetUserID)
	if err != nil {
		return err
	}
	var ownedGroups []uuid.UUID
	for rows.Next() {
		var gid uuid.UUID
		if err := rows.Scan(&gid); err != nil {
			rows.Close()
			return err
		}
		ownedGroups = append(ownedGroups, gid)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return err
	}

	for _, gid := range ownedGroups {
		var successor uuid.UUID
		err := tx.QueryRow(ctx, `
			SELECT user_id FROM group_members
			WHERE group_id = $1 AND user_id <> $2
			ORDER BY CASE role WHEN 'owner' THEN 0 WHEN 'admin' THEN 1 ELSE 2 END, joined_at ASC
			LIMIT 1
		`, gid, targetUserID).Scan(&successor)
		if errors.Is(err, pgx.ErrNoRows) {
			if _, err := tx.Exec(ctx, `DELETE FROM groups WHERE id = $1`, gid); err != nil {
				return err
			}
			continue
		}
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE groups SET created_by = $2, updated_at = NOW() WHERE id = $1`, gid, successor); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE group_members SET role = 'owner' WHERE group_id = $1 AND user_id = $2`, gid, successor); err != nil {
			return err
		}
	}

	tag, err := tx.Exec(ctx, `DELETE FROM users WHERE id = $1`, targetUserID)
	if err != nil {
		return err
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}
	return tx.Commit(ctx)
}

func (s *Service) SetAvatar(ctx context.Context, userID uuid.UUID, data []byte) (*User, error) {
	const maxAvatarBytes = 2 << 20 // 2 MB
	if len(data) == 0 || len(data) > maxAvatarBytes {
		return nil, fmt.Errorf("%w: avatar image must be between 1 byte and 2 MB", ErrInvalidInput)
	}
	detected := http.DetectContentType(data)
	switch detected {
	case "image/jpeg", "image/png", "image/webp":
	default:
		return nil, fmt.Errorf("%w: unsupported image format (use JPEG, PNG, or WebP)", ErrInvalidInput)
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var updatedAt time.Time
	err = tx.QueryRow(ctx, `
		INSERT INTO user_avatars (user_id, content_type, data, updated_at)
		VALUES ($1, $2, $3, NOW())
		ON CONFLICT (user_id) DO UPDATE SET
			content_type = EXCLUDED.content_type,
			data = EXCLUDED.data,
			updated_at = NOW()
		RETURNING updated_at
	`, userID, detected, data).Scan(&updatedAt)
	if err != nil {
		return nil, err
	}
	if _, err := tx.Exec(ctx, `UPDATE users SET avatar_updated_at = $2, updated_at = NOW() WHERE id = $1`, userID, updatedAt); err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return s.GetUser(ctx, userID)
}

func (s *Service) DeleteAvatar(ctx context.Context, userID uuid.UUID) (*User, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	if _, err := tx.Exec(ctx, `DELETE FROM user_avatars WHERE user_id = $1`, userID); err != nil {
		return nil, err
	}
	if _, err := tx.Exec(ctx, `UPDATE users SET avatar_updated_at = NULL, updated_at = NOW() WHERE id = $1`, userID); err != nil {
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return s.GetUser(ctx, userID)
}

func (s *Service) GetAvatar(ctx context.Context, userID uuid.UUID) (*AvatarData, error) {
	var av AvatarData
	err := s.pool.QueryRow(ctx, `
		SELECT content_type, data, updated_at
		FROM user_avatars
		WHERE user_id = $1
	`, userID).Scan(&av.ContentType, &av.Data, &av.UpdatedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	return &av, nil
}

func (s *Service) issueTokensTx(ctx context.Context, tx pgx.Tx, user User, deviceID string) (*TokenPair, error) {
	now := time.Now().UTC()
	accessExp := now.Add(s.accessTokenTTL)

	token := jwt.NewWithClaims(jwt.SigningMethodHS256, jwtClaims{
		Role: user.Role,
		RegisteredClaims: jwt.RegisteredClaims{
			Subject:   user.ID.String(),
			IssuedAt:  jwt.NewNumericDate(now),
			ExpiresAt: jwt.NewNumericDate(accessExp),
			Issuer:    "sanka",
		},
	})
	accessStr, err := token.SignedString(s.jwtSecret)
	if err != nil {
		return nil, err
	}

	rawRefresh, err := randomURLToken(32)
	if err != nil {
		return nil, err
	}
	refreshExp := now.Add(s.refreshTokenTTL)
	if _, err := tx.Exec(ctx, `
		INSERT INTO refresh_tokens (user_id, token_hash, device_id, expires_at)
		VALUES ($1, $2, $3, $4)
	`, user.ID, HashOpaqueToken(rawRefresh), deviceID, refreshExp); err != nil {
		return nil, err
	}

	return &TokenPair{
		AccessToken:  accessStr,
		RefreshToken: rawRefresh,
		ExpiresAt:    accessExp,
		User:         user,
	}, nil
}

func (s *Service) ParseAccessToken(tokenStr string) (*Claims, error) {
	parsed, err := jwt.ParseWithClaims(tokenStr, &jwtClaims{}, func(t *jwt.Token) (any, error) {
		if _, ok := t.Method.(*jwt.SigningMethodHMAC); !ok {
			return nil, ErrInvalidToken
		}
		return s.jwtSecret, nil
	})
	if err != nil || !parsed.Valid {
		return nil, ErrInvalidToken
	}
	jc, ok := parsed.Claims.(*jwtClaims)
	if !ok {
		return nil, ErrInvalidToken
	}
	uid, err := uuid.Parse(jc.Subject)
	if err != nil {
		return nil, ErrInvalidToken
	}
	return &Claims{UserID: uid, Role: jc.Role}, nil
}

type contextKey string

const claimsContextKey contextKey = "sanka_auth_claims"

func ClaimsFromContext(ctx context.Context) (*Claims, bool) {
	c, ok := ctx.Value(claimsContextKey).(*Claims)
	return c, ok
}

func (s *Service) AuthenticateMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw := ""
		authHeader := r.Header.Get("Authorization")
		if strings.HasPrefix(strings.ToLower(authHeader), "bearer ") {
			raw = strings.TrimSpace(authHeader[7:])
		} else if q := strings.TrimSpace(r.URL.Query().Get("token")); q != "" {
			raw = q
		}
		if raw == "" {
			http.Error(w, `{"error":"unauthorized"}`, http.StatusUnauthorized)
			return
		}
		claims, err := s.ParseAccessToken(raw)
		if err != nil {
			http.Error(w, `{"error":"invalid or expired token"}`, http.StatusUnauthorized)
			return
		}
		var isActive bool
		if err := s.pool.QueryRow(r.Context(), `SELECT is_active FROM users WHERE id = $1`, claims.UserID).Scan(&isActive); err != nil || !isActive {
			http.Error(w, `{"error":"account is no longer active"}`, http.StatusUnauthorized)
			return
		}
		ctx := context.WithValue(r.Context(), claimsContextKey, claims)
		next.ServeHTTP(w, r.WithContext(ctx))
	})
}

func RequireAdminMiddleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		claims, ok := ClaimsFromContext(r.Context())
		if !ok || claims.Role != "admin" {
			http.Error(w, `{"error":"admin access required"}`, http.StatusForbidden)
			return
		}
		next.ServeHTTP(w, r)
	})
}
