package auth

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
)

const (
	ProviderApple  = "apple"
	ProviderGoogle = "google"

	defaultAppleJWKSURL  = "https://appleid.apple.com/auth/keys"
	defaultGoogleJWKSURL = "https://www.googleapis.com/oauth2/v3/certs"
	defaultJWKSTTL       = 6 * time.Hour
)

var (
	ErrOAuthDisabled     = errors.New("oauth sign-in provider is not enabled on this server")
	ErrInvalidOAuthToken = errors.New("invalid or unverifiable oauth identity token")
)

type OAuthConfig struct {
	AppleEnabled    bool
	AppleClientIDs  []string
	GoogleClientIDs []string
	GoogleWebID     string

	// Optional overrides for unit testing.
	AppleJWKSURL  string
	GoogleJWKSURL string
	HTTPClient    *http.Client
}

type OAuthIdentity struct {
	Provider string
	Subject  string
	Email    string
	Name     string
}

type OAuthVerifier struct {
	appleEnabled   bool
	appleClients   map[string]struct{}
	googleClients  map[string]struct{}
	googleWebID    string
	appleJWKSURL   string
	googleJWKSURL  string
	httpClient     *http.Client
	mu             sync.RWMutex
	jwksCache      map[string]cachedJWKS
}

type cachedJWKS struct {
	keys      map[string]*rsa.PublicKey
	fetchedAt time.Time
}

type jwksDocument struct {
	Keys []jwkKey `json:"keys"`
}

type jwkKey struct {
	Kty string `json:"kty"`
	Kid string `json:"kid"`
	N   string `json:"n"`
	E   string `json:"e"`
}

type oidcClaims struct {
	Email         string `json:"email"`
	EmailVerified any    `json:"email_verified"`
	Name          string `json:"name"`
	Nonce         string `json:"nonce"`
	jwt.RegisteredClaims
}

func NewOAuthVerifier(cfg OAuthConfig) *OAuthVerifier {
	appleClients := make(map[string]struct{}, len(cfg.AppleClientIDs))
	for _, id := range cfg.AppleClientIDs {
		if t := strings.TrimSpace(id); t != "" {
			appleClients[t] = struct{}{}
		}
	}
	googleClients := make(map[string]struct{}, len(cfg.GoogleClientIDs))
	for _, id := range cfg.GoogleClientIDs {
		if t := strings.TrimSpace(id); t != "" {
			googleClients[t] = struct{}{}
		}
	}
	googleWebID := strings.TrimSpace(cfg.GoogleWebID)
	if googleWebID != "" {
		googleClients[googleWebID] = struct{}{}
	}

	appleURL := cfg.AppleJWKSURL
	if appleURL == "" {
		appleURL = defaultAppleJWKSURL
	}
	googleURL := cfg.GoogleJWKSURL
	if googleURL == "" {
		googleURL = defaultGoogleJWKSURL
	}
	client := cfg.HTTPClient
	if client == nil {
		client = &http.Client{Timeout: 10 * time.Second}
	}

	return &OAuthVerifier{
		appleEnabled:  cfg.AppleEnabled && len(appleClients) > 0,
		appleClients:  appleClients,
		googleClients: googleClients,
		googleWebID:   googleWebID,
		appleJWKSURL:  appleURL,
		googleJWKSURL: googleURL,
		httpClient:    client,
		jwksCache:     make(map[string]cachedJWKS),
	}
}

func (v *OAuthVerifier) EnabledProviders() []string {
	if v == nil {
		return []string{}
	}
	out := make([]string, 0, 2)
	if v.appleEnabled {
		out = append(out, ProviderApple)
	}
	if len(v.googleClients) > 0 {
		out = append(out, ProviderGoogle)
	}
	return out
}

func (v *OAuthVerifier) GoogleWebClientID() string {
	if v == nil {
		return ""
	}
	return v.googleWebID
}

func (v *OAuthVerifier) Verify(ctx context.Context, provider, idToken, rawNonce string) (*OAuthIdentity, error) {
	if v == nil {
		return nil, ErrOAuthDisabled
	}
	p := strings.ToLower(strings.TrimSpace(provider))
	rawToken := strings.TrimSpace(idToken)
	if rawToken == "" {
		return nil, fmt.Errorf("%w: missing id_token", ErrInvalidOAuthToken)
	}

	var jwksURL string
	var allowedAuds map[string]struct{}
	var validIssuers map[string]struct{}

	switch p {
	case ProviderApple:
		if !v.appleEnabled {
			return nil, ErrOAuthDisabled
		}
		jwksURL = v.appleJWKSURL
		allowedAuds = v.appleClients
		validIssuers = map[string]struct{}{
			"https://appleid.apple.com": {},
		}
	case ProviderGoogle:
		if len(v.googleClients) == 0 {
			return nil, ErrOAuthDisabled
		}
		jwksURL = v.googleJWKSURL
		allowedAuds = v.googleClients
		validIssuers = map[string]struct{}{
			"https://accounts.google.com": {},
			"accounts.google.com":         {},
		}
	default:
		return nil, fmt.Errorf("%w: unsupported provider", ErrInvalidInput)
	}

	claims := &oidcClaims{}
	keyFunc := func(forceRefresh bool) jwt.Keyfunc {
		return func(token *jwt.Token) (any, error) {
			if _, ok := token.Method.(*jwt.SigningMethodRSA); !ok || token.Method.Alg() != "RS256" {
				return nil, fmt.Errorf("unexpected signing method: %v", token.Header["alg"])
			}
			kid, _ := token.Header["kid"].(string)
			if strings.TrimSpace(kid) == "" {
				return nil, errors.New("missing kid header")
			}
			key, err := v.getKey(ctx, p, jwksURL, kid, forceRefresh)
			if err != nil {
				return nil, err
			}
			return key, nil
		}
	}

	parsed, err := jwt.ParseWithClaims(rawToken, claims, keyFunc(false), jwt.WithLeeway(30*time.Second))
	if err != nil && errors.Is(err, errJWKSKeyNotFound) {
		claims = &oidcClaims{}
		parsed, err = jwt.ParseWithClaims(rawToken, claims, keyFunc(true), jwt.WithLeeway(30*time.Second))
	}
	if err != nil || parsed == nil || !parsed.Valid {
		return nil, fmt.Errorf("%w: %v", ErrInvalidOAuthToken, err)
	}

	if _, ok := validIssuers[claims.Issuer]; !ok {
		return nil, fmt.Errorf("%w: invalid issuer", ErrInvalidOAuthToken)
	}

	audMatched := false
	for _, aud := range claims.Audience {
		if _, ok := allowedAuds[aud]; ok {
			audMatched = true
			break
		}
	}
	if !audMatched {
		return nil, fmt.Errorf("%w: invalid audience", ErrInvalidOAuthToken)
	}

	sub := strings.TrimSpace(claims.Subject)
	if sub == "" {
		return nil, fmt.Errorf("%w: missing subject", ErrInvalidOAuthToken)
	}

	if rn := strings.TrimSpace(rawNonce); rn != "" {
		tokenNonce := strings.TrimSpace(claims.Nonce)
		if tokenNonce == "" {
			return nil, fmt.Errorf("%w: missing nonce", ErrInvalidOAuthToken)
		}
		sum := sha256.Sum256([]byte(rn))
		hashedNonce := hex.EncodeToString(sum[:])
		if subtle.ConstantTimeCompare([]byte(tokenNonce), []byte(hashedNonce)) != 1 &&
			subtle.ConstantTimeCompare([]byte(tokenNonce), []byte(rn)) != 1 {
			return nil, fmt.Errorf("%w: nonce mismatch", ErrInvalidOAuthToken)
		}
	}

	email := strings.TrimSpace(strings.ToLower(claims.Email))
	if email != "" && claims.EmailVerified != nil && !isVerifiedClaim(claims.EmailVerified) {
		email = ""
	}

	return &OAuthIdentity{
		Provider: p,
		Subject:  sub,
		Email:    email,
		Name:     strings.TrimSpace(claims.Name),
	}, nil
}

func isVerifiedClaim(raw any) bool {
	switch val := raw.(type) {
	case bool:
		return val
	case string:
		return strings.EqualFold(strings.TrimSpace(val), "true")
	default:
		return false
	}
}

var errJWKSKeyNotFound = errors.New("jwks key not found")

func (v *OAuthVerifier) getKey(ctx context.Context, provider, jwksURL, kid string, forceRefresh bool) (*rsa.PublicKey, error) {
	if !forceRefresh {
		v.mu.RLock()
		entry, ok := v.jwksCache[provider]
		v.mu.RUnlock()
		if ok && time.Since(entry.fetchedAt) < defaultJWKSTTL {
			if key, found := entry.keys[kid]; found {
				return key, nil
			}
			return nil, errJWKSKeyNotFound
		}
	}

	keys, err := v.fetchJWKS(ctx, jwksURL)
	if err != nil {
		return nil, err
	}

	v.mu.Lock()
	v.jwksCache[provider] = cachedJWKS{keys: keys, fetchedAt: time.Now()}
	v.mu.Unlock()

	key, found := keys[kid]
	if !found {
		return nil, errJWKSKeyNotFound
	}
	return key, nil
}

func (v *OAuthVerifier) fetchJWKS(ctx context.Context, url string) (map[string]*rsa.PublicKey, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	resp, err := v.httpClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("jwks fetch failed: status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil, err
	}
	var doc jwksDocument
	if err := json.Unmarshal(body, &doc); err != nil {
		return nil, err
	}
	out := make(map[string]*rsa.PublicKey, len(doc.Keys))
	for _, k := range doc.Keys {
		if k.Kty != "RSA" || k.Kid == "" || k.N == "" || k.E == "" {
			continue
		}
		pub, err := parseRSAPublicKey(k.N, k.E)
		if err != nil {
			continue
		}
		out[k.Kid] = pub
	}
	if len(out) == 0 {
		return nil, errors.New("jwks document contained no usable RSA keys")
	}
	return out, nil
}

func parseRSAPublicKey(nB64, eB64 string) (*rsa.PublicKey, error) {
	nBytes, err := base64.RawURLEncoding.DecodeString(nB64)
	if err != nil {
		return nil, err
	}
	eBytes, err := base64.RawURLEncoding.DecodeString(eB64)
	if err != nil {
		return nil, err
	}
	n := new(big.Int).SetBytes(nBytes)
	e := new(big.Int).SetBytes(eBytes)
	if !e.IsInt64() || e.Int64() <= 0 {
		return nil, errors.New("invalid RSA exponent")
	}
	return &rsa.PublicKey{N: n, E: int(e.Int64())}, nil
}

func sanitizeUsernameBase(candidates ...string) string {
	for _, raw := range candidates {
		s := strings.ToLower(strings.TrimSpace(raw))
		if at := strings.IndexByte(s, '@'); at > 0 {
			s = s[:at]
		}
		var b strings.Builder
		for _, r := range s {
			if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') || r == '_' || r == '.' || r == '-' {
				b.WriteRune(r)
			} else if r == ' ' {
				b.WriteByte('_')
			}
		}
		clean := strings.Trim(b.String(), "._-")
		if len(clean) > 24 {
			clean = clean[:24]
		}
		if len(clean) >= 3 && usernamePattern.MatchString(clean) {
			return clean
		}
	}
	return "sanka_user"
}

func randomHexSuffix(nBytes int) string {
	buf := make([]byte, nBytes)
	if _, err := rand.Read(buf); err != nil {
		return fmt.Sprintf("%04x", time.Now().UnixNano()&0xffff)
	}
	return hex.EncodeToString(buf)
}

// LoginOrRegisterOAuth verifies an Apple or Google OIDC ID token and either signs in the
// linked Sanka account or creates a new member account (respecting openRegistration / inviteToken).
func (s *Service) LoginOrRegisterOAuth(
	ctx context.Context,
	verifier *OAuthVerifier,
	provider, idToken, rawNonce, requestedDisplayName, inviteToken, deviceID string,
	openRegistration bool,
) (*TokenPair, bool, error) {
	ident, err := verifier.Verify(ctx, provider, idToken, rawNonce)
	if err != nil {
		return nil, false, err
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	// 1. Existing linked identity -> log in.
	var user User
	var avatarUpdatedAt *time.Time
	var pwHash string
	var usernameChangedAt *time.Time
	err = tx.QueryRow(ctx, `
		SELECT u.id, u.username, u.display_name, u.avatar_color, u.avatar_updated_at, u.password_hash, u.username_changed_at,
		       u.role, u.is_active, u.global_sharing_enabled, u.sharing_paused_until, u.created_at
		FROM user_identities ui
		JOIN users u ON u.id = ui.user_id
		WHERE ui.provider = $1 AND ui.provider_subject = $2
	`, ident.Provider, ident.Subject).Scan(
		&user.ID, &user.Username, &user.DisplayName, &user.AvatarColor, &avatarUpdatedAt, &pwHash, &usernameChangedAt,
		&user.Role, &user.IsActive, &user.GlobalSharingEnabled, &user.SharingPausedUntil, &user.CreatedAt,
	)
	if err == nil {
		user.AvatarURL = FormatAvatarURL(user.ID, avatarUpdatedAt)
		user.HasPassword = pwHash != ""
		user.UsernameChanged = usernameChangedAt != nil
		if !user.IsActive {
			return nil, false, ErrAccountDisabled
		}
		pair, err := s.issueTokensTx(ctx, tx, user, deviceID)
		if err != nil {
			return nil, false, err
		}
		if err := tx.Commit(ctx); err != nil {
			return nil, false, err
		}
		return pair, false, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, false, err
	}

	// 2. New identity -> enforce registration policy.
	if !openRegistration {
		token, shortCode := normalizeInviteInput(inviteToken)
		if token == "" {
			return nil, false, ErrRegistrationClosed
		}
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
			return nil, false, ErrInvalidInvite
		}
		if err != nil {
			return nil, false, err
		}
	}

	displayName := strings.TrimSpace(requestedDisplayName)
	if displayName == "" {
		displayName = strings.TrimSpace(ident.Name)
	}
	if displayName == "" && ident.Email != "" {
		if at := strings.IndexByte(ident.Email, '@'); at > 0 {
			displayName = ident.Email[:at]
		}
	}
	if displayName == "" {
		displayName = "Sanka User"
	}
	if len(displayName) > 64 {
		displayName = displayName[:64]
	}

	baseUsername := sanitizeUsernameBase(ident.Email, displayName)
	var created User
	var insertErr error
	for attempt := 0; attempt < 8; attempt++ {
		candidate := baseUsername
		if attempt > 0 {
			candidate = fmt.Sprintf("%s_%s", baseUsername, randomHexSuffix(2))
		}
		if _, err := tx.Exec(ctx, `SAVEPOINT oauth_user_insert`); err != nil {
			return nil, false, err
		}
		insertErr = tx.QueryRow(ctx, `
			INSERT INTO users (username, display_name, avatar_color, password_hash, role, is_bootstrap_admin)
			VALUES ($1, $2, $3, '', 'member', FALSE)
			RETURNING id, username, display_name, avatar_color, role, is_active, global_sharing_enabled, sharing_paused_until, created_at
		`, candidate, displayName, pickAvatarColor(candidate)).Scan(
			&created.ID, &created.Username, &created.DisplayName, &created.AvatarColor, &created.Role,
			&created.IsActive, &created.GlobalSharingEnabled, &created.SharingPausedUntil, &created.CreatedAt,
		)
		if insertErr == nil {
			_, _ = tx.Exec(ctx, `RELEASE SAVEPOINT oauth_user_insert`)
			break
		}
		_, _ = tx.Exec(ctx, `ROLLBACK TO SAVEPOINT oauth_user_insert`)
		var pgErr *pgconn.PgError
		if errors.As(insertErr, &pgErr) && pgErr.Code == "23505" {
			continue
		}
		return nil, false, insertErr
	}
	if insertErr != nil {
		return nil, false, ErrUsernameTaken
	}
	created.HasPassword = false

	if _, err := tx.Exec(ctx, `
		INSERT INTO user_identities (user_id, provider, provider_subject, email)
		VALUES ($1, $2, $3, $4)
	`, created.ID, ident.Provider, ident.Subject, ident.Email); err != nil {
		return nil, false, err
	}

	pair, err := s.issueTokensTx(ctx, tx, created, deviceID)
	if err != nil {
		return nil, false, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, false, err
	}
	return pair, true, nil
}
