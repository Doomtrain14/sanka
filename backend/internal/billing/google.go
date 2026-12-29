package billing

import (
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"

	"github.com/google/uuid"
)

const (
	defaultGooglePlayAPIBase  = "https://androidpublisher.googleapis.com"
	defaultGooglePlayTokenURL = "https://oauth2.googleapis.com/token"
	googlePlayPublisherScope  = "https://www.googleapis.com/auth/androidpublisher"
)

type googleServiceAccount struct {
	ClientEmail string `json:"client_email"`
	PrivateKey  string `json:"private_key"`
	TokenURI    string `json:"token_uri"`
}

// GoogleSubscriptionV2 mirrors the subset of Android Publisher API v3
// purchases.subscriptionsv2.get fields needed for Sanka entitlement verification.
type GoogleSubscriptionV2 struct {
	SubscriptionState   string `json:"subscriptionState"`
	LinkedPurchaseToken string `json:"linkedPurchaseToken"`
	TestPurchase        *struct{} `json:"testPurchase"`
	LineItems           []struct {
		ProductID       string `json:"productId"`
		ExpiryTime      string `json:"expiryTime"`
		AutoRenewingPlan *struct {
			AutoRenewEnabled bool `json:"autoRenewEnabled"`
		} `json:"autoRenewingPlan"`
	} `json:"lineItems"`
}

type GooglePubSubEnvelope struct {
	Message struct {
		Data      string `json:"data"`
		MessageID string `json:"messageId"`
	} `json:"message"`
}

type GoogleRTDNPayload struct {
	PackageName              string `json:"packageName"`
	SubscriptionNotification *struct {
		Version          string `json:"version"`
		NotificationType int    `json:"notificationType"`
		PurchaseToken    string `json:"purchaseToken"`
		SubscriptionID   string `json:"subscriptionId"`
	} `json:"subscriptionNotification"`
}

func googlePlayTxKey(purchaseToken string) string {
	sum := sha256.Sum256([]byte(strings.TrimSpace(purchaseToken)))
	return "gplay:" + hex.EncodeToString(sum[:16])
}

func deriveGoogleStatus(sub *GoogleSubscriptionV2, now time.Time) (status string, productID string, expiresAt *time.Time, autoRenew bool) {
	if sub == nil || len(sub.LineItems) == 0 {
		return "expired", "", nil, false
	}
	item := sub.LineItems[0]
	productID = strings.TrimSpace(item.ProductID)
	if item.ExpiryTime != "" {
		if t, err := time.Parse(time.RFC3339, item.ExpiryTime); err == nil {
			u := t.UTC()
			expiresAt = &u
		}
	}
	if item.AutoRenewingPlan != nil {
		autoRenew = item.AutoRenewingPlan.AutoRenewEnabled
	}

	switch strings.ToUpper(strings.TrimSpace(sub.SubscriptionState)) {
	case "SUBSCRIPTION_STATE_ACTIVE":
		status = "active"
	case "SUBSCRIPTION_STATE_IN_GRACE_PERIOD":
		status = "grace_period"
	case "SUBSCRIPTION_STATE_CANCELED":
		if expiresAt != nil && expiresAt.After(now) {
			status = "active"
		} else {
			status = "expired"
		}
		autoRenew = false
	case "SUBSCRIPTION_STATE_ON_HOLD", "SUBSCRIPTION_STATE_PAUSED":
		status = "expired"
	case "SUBSCRIPTION_STATE_REVOKED":
		status = "revoked"
		autoRenew = false
	default:
		if expiresAt != nil && expiresAt.After(now) {
			status = "active"
		} else {
			status = "expired"
		}
	}
	return status, productID, expiresAt, autoRenew
}

func (s *Service) loadGoogleServiceAccount() (*googleServiceAccount, error) {
	cfg := s.Settings()
	var raw []byte
	switch {
	case strings.TrimSpace(cfg.GooglePlayServiceAccountJSON) != "":
		raw = []byte(cfg.GooglePlayServiceAccountJSON)
	case strings.TrimSpace(cfg.GooglePlayServiceAccountFile) != "":
		b, err := os.ReadFile(strings.TrimSpace(cfg.GooglePlayServiceAccountFile))
		if err != nil {
			return nil, fmt.Errorf("read google play service account: %w", err)
		}
		raw = b
	default:
		return nil, fmt.Errorf("%w: Google Play billing credentials are not configured on this server", ErrInvalidReceipt)
	}
	var sa googleServiceAccount
	if err := json.Unmarshal(raw, &sa); err != nil {
		return nil, fmt.Errorf("parse google play service account: %w", err)
	}
	if sa.ClientEmail == "" || sa.PrivateKey == "" {
		return nil, fmt.Errorf("%w: incomplete google play service account json", ErrInvalidReceipt)
	}
	return &sa, nil
}

func signGoogleJWT(sa *googleServiceAccount, tokenURL string, now time.Time) (string, error) {
	block, _ := pem.Decode([]byte(sa.PrivateKey))
	if block == nil {
		return "", fmt.Errorf("invalid service account PEM key")
	}
	var rsaKey *rsa.PrivateKey
	if k, err := x509.ParsePKCS8PrivateKey(block.Bytes); err == nil {
		if rk, ok := k.(*rsa.PrivateKey); ok {
			rsaKey = rk
		}
	}
	if rsaKey == nil {
		k, err := x509.ParsePKCS1PrivateKey(block.Bytes)
		if err != nil {
			return "", fmt.Errorf("parse rsa private key: %w", err)
		}
		rsaKey = k
	}

	hdr, _ := json.Marshal(map[string]string{"alg": "RS256", "typ": "JWT"})
	claims, _ := json.Marshal(map[string]any{
		"iss":   sa.ClientEmail,
		"scope": googlePlayPublisherScope,
		"aud":   tokenURL,
		"iat":   now.Unix(),
		"exp":   now.Add(55 * time.Minute).Unix(),
	})
	signingInput := base64.RawURLEncoding.EncodeToString(hdr) + "." + base64.RawURLEncoding.EncodeToString(claims)
	sum := sha256.Sum256([]byte(signingInput))
	sig, err := rsa.SignPKCS1v15(rand.Reader, rsaKey, crypto.SHA256, sum[:])
	if err != nil {
		return "", err
	}
	return signingInput + "." + base64.RawURLEncoding.EncodeToString(sig), nil
}

func (s *Service) googlePlayToken(ctx context.Context) (string, error) {
	s.gplayMu.Lock()
	if s.gplayAccessToken != "" && time.Now().Add(2*time.Minute).Before(s.gplayTokenExp) {
		tok := s.gplayAccessToken
		s.gplayMu.Unlock()
		return tok, nil
	}
	s.gplayMu.Unlock()

	sa, err := s.loadGoogleServiceAccount()
	if err != nil {
		return "", err
	}
	tokenURL := s.gplayTokenURL
	if tokenURL == "" {
		tokenURL = sa.TokenURI
	}
	if tokenURL == "" {
		tokenURL = defaultGooglePlayTokenURL
	}
	assertion, err := signGoogleJWT(sa, tokenURL, time.Now().UTC())
	if err != nil {
		return "", err
	}

	form := url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"},
		"assertion":  {assertion},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, tokenURL, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")

	client := &http.Client{Timeout: 10 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("%w: google oauth token error %d", ErrInvalidReceipt, resp.StatusCode)
	}
	var out struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int    `json:"expires_in"`
	}
	if err := json.Unmarshal(body, &out); err != nil || out.AccessToken == "" {
		return "", fmt.Errorf("%w: invalid google oauth response", ErrInvalidReceipt)
	}

	exp := time.Now().Add(time.Duration(out.ExpiresIn) * time.Second)
	s.gplayMu.Lock()
	s.gplayAccessToken = out.AccessToken
	s.gplayTokenExp = exp
	s.gplayMu.Unlock()
	return out.AccessToken, nil
}

func (s *Service) fetchGoogleSubscriptionV2(ctx context.Context, purchaseToken string) (*GoogleSubscriptionV2, error) {
	cfg := s.Settings()
	pkg := strings.TrimSpace(cfg.GooglePlayPackageName)
	if pkg == "" {
		pkg = "com.sanka.app"
	}
	tok, err := s.googlePlayToken(ctx)
	if err != nil {
		return nil, err
	}
	base := s.gplayAPIBase
	if base == "" {
		base = defaultGooglePlayAPIBase
	}
	endpoint := fmt.Sprintf("%s/androidpublisher/v3/applications/%s/purchases/subscriptionsv2/tokens/%s",
		strings.TrimRight(base, "/"), url.PathEscape(pkg), url.PathEscape(strings.TrimSpace(purchaseToken)))
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Authorization", "Bearer "+tok)

	client := &http.Client{Timeout: 10 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if resp.StatusCode == http.StatusNotFound || resp.StatusCode == http.StatusBadRequest {
		return nil, fmt.Errorf("%w: google play rejected purchase token", ErrInvalidReceipt)
	}
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("google play API returned %d", resp.StatusCode)
	}
	var sub GoogleSubscriptionV2
	if err := json.Unmarshal(body, &sub); err != nil {
		return nil, fmt.Errorf("%w: unreadable google play subscription", ErrInvalidReceipt)
	}
	return &sub, nil
}

// VerifyAndRecordGooglePurchase verifies an Android Play Billing purchase token via Google Play
// Developer API v3 and persists the user's subscription entitlement.
func (s *Service) VerifyAndRecordGooglePurchase(ctx context.Context, userID uuid.UUID, productIDHint, purchaseToken string) (*Entitlements, error) {
	if !s.Enabled() {
		return nil, ErrBillingDisabled
	}
	token := strings.TrimSpace(purchaseToken)
	if token == "" {
		return nil, fmt.Errorf("%w: purchase_token is required", ErrInvalidReceipt)
	}
	sub, err := s.fetchGoogleSubscriptionV2(ctx, token)
	if err != nil {
		return nil, err
	}
	status, productID, expiresAt, autoRenew := deriveGoogleStatus(sub, time.Now().UTC())
	if productID == "" {
		productID = strings.TrimSpace(productIDHint)
	}
	tier, ok := ProductTier(productID)
	if !ok {
		return nil, fmt.Errorf("%w: unrecognized product_id %q", ErrInvalidReceipt, productID)
	}
	env := "Production"
	if sub.TestPurchase != nil {
		if !s.Settings().AllowSandbox {
			return nil, fmt.Errorf("%w: test purchases disabled", ErrInvalidReceipt)
		}
		env = "Sandbox"
	}

	// If this purchase upgraded/replaced an earlier Google Play token, mark the old row expired.
	if sub.LinkedPurchaseToken != "" {
		falseVal := false
		_ = s.UpdateByOriginalTransactionID(ctx, googlePlayTxKey(sub.LinkedPurchaseToken), "", "", "expired", env, nil, &falseVal)
	}

	if err := s.UpsertSubscription(ctx, userID, "google", productID, googlePlayTxKey(token), tier, status, env, expiresAt, autoRenew); err != nil {
		return nil, err
	}
	return s.GetEntitlements(ctx, userID)
}

// GoogleRTDNTokenValid checks the optional shared webhook secret query param when configured.
func (s *Service) GoogleRTDNTokenValid(supplied string) bool {
	expected := strings.TrimSpace(s.Settings().GooglePlayRTDNToken)
	if expected == "" {
		return true
	}
	return strings.TrimSpace(supplied) == expected
}

// HandleGoogleWebhook processes a Google Play Real-Time Developer Notification (Pub/Sub push).
func (s *Service) HandleGoogleWebhook(ctx context.Context, envelope GooglePubSubEnvelope) error {
	if !s.Enabled() {
		return nil
	}
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(envelope.Message.Data))
	if err != nil {
		return fmt.Errorf("%w: invalid pubsub base64 payload", ErrInvalidReceipt)
	}
	var payload GoogleRTDNPayload
	if err := json.Unmarshal(raw, &payload); err != nil {
		return fmt.Errorf("%w: invalid rtdn json", ErrInvalidReceipt)
	}
	if payload.SubscriptionNotification == nil || strings.TrimSpace(payload.SubscriptionNotification.PurchaseToken) == "" {
		return nil
	}
	token := strings.TrimSpace(payload.SubscriptionNotification.PurchaseToken)
	sub, err := s.fetchGoogleSubscriptionV2(ctx, token)
	if err != nil {
		return err
	}
	status, productID, expiresAt, autoRenew := deriveGoogleStatus(sub, time.Now().UTC())
	if productID == "" {
		productID = payload.SubscriptionNotification.SubscriptionID
	}
	tier, _ := ProductTier(productID)
	env := "Production"
	if sub.TestPurchase != nil {
		env = "Sandbox"
	}
	return s.UpdateByOriginalTransactionID(ctx, googlePlayTxKey(token), productID, tier, status, env, expiresAt, &autoRenew)
}
