package auth

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/big"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"

	"github.com/golang-jwt/jwt/v5"
)

func testJWKFromPublicKey(kid string, pub *rsa.PublicKey) jwkKey {
	return jwkKey{
		Kty: "RSA",
		Kid: kid,
		N:   base64.RawURLEncoding.EncodeToString(pub.N.Bytes()),
		E:   base64.RawURLEncoding.EncodeToString(big.NewInt(int64(pub.E)).Bytes()),
	}
}

func signTestOIDC(t *testing.T, priv *rsa.PrivateKey, kid string, claims jwt.MapClaims) string {
	t.Helper()
	tok := jwt.NewWithClaims(jwt.SigningMethodRS256, claims)
	tok.Header["kid"] = kid
	signed, err := tok.SignedString(priv)
	if err != nil {
		t.Fatalf("sign token: %v", err)
	}
	return signed
}

func TestOAuthVerifier_AppleAndGoogle(t *testing.T) {
	key1, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("generate rsa key1: %v", err)
	}
	key2, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("generate rsa key2: %v", err)
	}

	var rotated atomic.Bool
	jwksSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		keys := []jwkKey{testJWKFromPublicKey("k1", &key1.PublicKey)}
		if rotated.Load() {
			keys = append(keys, testJWKFromPublicKey("k2", &key2.PublicKey))
		}
		_ = json.NewEncoder(w).Encode(jwksDocument{Keys: keys})
	}))
	defer jwksSrv.Close()

	verifier := NewOAuthVerifier(OAuthConfig{
		AppleEnabled:    true,
		AppleClientIDs:  []string{"com.sanka.app"},
		GoogleClientIDs: []string{"ios-client.apps.googleusercontent.com"},
		GoogleWebID:     "web-client.apps.googleusercontent.com",
		AppleJWKSURL:    jwksSrv.URL,
		GoogleJWKSURL:   jwksSrv.URL,
		HTTPClient:      jwksSrv.Client(),
	})

	providers := verifier.EnabledProviders()
	if len(providers) != 2 || providers[0] != ProviderApple || providers[1] != ProviderGoogle {
		t.Fatalf("unexpected enabled providers: %v", providers)
	}

	now := time.Now()
	rawNonce := "apple-random-nonce-123"
	nonceSum := sha256.Sum256([]byte(rawNonce))
	appleToken := signTestOIDC(t, key1, "k1", jwt.MapClaims{
		"iss":            "https://appleid.apple.com",
		"aud":            "com.sanka.app",
		"sub":            "000123.apple.subject",
		"email":          "Alex@privaterelay.appleid.com",
		"email_verified": "true",
		"nonce":          hex.EncodeToString(nonceSum[:]),
		"iat":            now.Unix(),
		"exp":            now.Add(10 * time.Minute).Unix(),
	})

	ident, err := verifier.Verify(context.Background(), ProviderApple, appleToken, rawNonce)
	if err != nil {
		t.Fatalf("verify apple token: %v", err)
	}
	if ident.Provider != ProviderApple || ident.Subject != "000123.apple.subject" || ident.Email != "alex@privaterelay.appleid.com" {
		t.Fatalf("unexpected apple identity: %+v", ident)
	}

	// Wrong nonce should fail.
	if _, err := verifier.Verify(context.Background(), ProviderApple, appleToken, "wrong-nonce"); !errors.Is(err, ErrInvalidOAuthToken) {
		t.Fatalf("expected ErrInvalidOAuthToken on nonce mismatch, got %v", err)
	}

	// Google token with web client audience.
	googleToken := signTestOIDC(t, key1, "k1", jwt.MapClaims{
		"iss":            "https://accounts.google.com",
		"aud":            "web-client.apps.googleusercontent.com",
		"sub":            "google-sub-999",
		"email":          "maya@gmail.com",
		"email_verified": true,
		"name":           "Maya Santos",
		"iat":            now.Unix(),
		"exp":            now.Add(10 * time.Minute).Unix(),
	})
	gIdent, err := verifier.Verify(context.Background(), ProviderGoogle, googleToken, "")
	if err != nil {
		t.Fatalf("verify google token: %v", err)
	}
	if gIdent.Subject != "google-sub-999" || gIdent.Name != "Maya Santos" || gIdent.Email != "maya@gmail.com" {
		t.Fatalf("unexpected google identity: %+v", gIdent)
	}

	// Key rotation: token signed with k2 should trigger a JWKS refresh and succeed.
	rotated.Store(true)
	rotatedToken := signTestOIDC(t, key2, "k2", jwt.MapClaims{
		"iss": "accounts.google.com",
		"aud": "ios-client.apps.googleusercontent.com",
		"sub": "google-sub-rotated",
		"iat": now.Unix(),
		"exp": now.Add(10 * time.Minute).Unix(),
	})
	rIdent, err := verifier.Verify(context.Background(), ProviderGoogle, rotatedToken, "")
	if err != nil {
		t.Fatalf("verify rotated google token: %v", err)
	}
	if rIdent.Subject != "google-sub-rotated" {
		t.Fatalf("unexpected rotated subject: %s", rIdent.Subject)
	}

	// Wrong audience and expired token must fail.
	badAud := signTestOIDC(t, key1, "k1", jwt.MapClaims{
		"iss": "https://accounts.google.com",
		"aud": "other-app.apps.googleusercontent.com",
		"sub": "google-sub-999",
		"exp": now.Add(10 * time.Minute).Unix(),
	})
	if _, err := verifier.Verify(context.Background(), ProviderGoogle, badAud, ""); !errors.Is(err, ErrInvalidOAuthToken) {
		t.Fatalf("expected ErrInvalidOAuthToken for wrong aud, got %v", err)
	}

	expired := signTestOIDC(t, key1, "k1", jwt.MapClaims{
		"iss": "https://appleid.apple.com",
		"aud": "com.sanka.app",
		"sub": "sub-exp",
		"exp": now.Add(-5 * time.Minute).Unix(),
	})
	if _, err := verifier.Verify(context.Background(), ProviderApple, expired, ""); !errors.Is(err, ErrInvalidOAuthToken) {
		t.Fatalf("expected ErrInvalidOAuthToken for expired token, got %v", err)
	}

	// Disabled provider returns ErrOAuthDisabled.
	disabled := NewOAuthVerifier(OAuthConfig{})
	if _, err := disabled.Verify(context.Background(), ProviderApple, appleToken, rawNonce); !errors.Is(err, ErrOAuthDisabled) {
		t.Fatalf("expected ErrOAuthDisabled, got %v", err)
	}
}

func TestSanitizeUsernameBase(t *testing.T) {
	if got := sanitizeUsernameBase("Alex.Cruz@example.com", "Alex"); got != "alex.cruz" {
		t.Fatalf("got %q, want alex.cruz", got)
	}
	if got := sanitizeUsernameBase("", "  Juan Dela Cruz! "); got != "juan_dela_cruz" {
		t.Fatalf("got %q, want juan_dela_cruz", got)
	}
	if got := sanitizeUsernameBase("a", "!"); got != "sanka_user" {
		t.Fatalf("got %q, want sanka_user", got)
	}
}
