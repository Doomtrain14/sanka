package notify

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/rsa"
	"crypto/x509"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/config"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/golang-jwt/jwt/v5"
	"github.com/google/uuid"
)

type PushMessage struct {
	Title string
	Body  string
	Data  map[string]string
}

type Dispatcher struct {
	devices    *devices.Service
	httpClient *http.Client

	// APNs config (enabled when apnsKey != nil)
	apnsKey        *ecdsa.PrivateKey
	apnsTeamID     string
	apnsKeyID      string
	apnsBundleID   string
	apnsBaseURL    string
	apnsMu         sync.Mutex
	apnsJWT        string
	apnsJWTExpires time.Time

	// FCM HTTP v1 config (enabled when fcmKey != nil)
	fcmKey         *rsa.PrivateKey
	fcmClientEmail string
	fcmProjectID   string
	fcmTokenURL    string
	fcmMu          sync.Mutex
	fcmAccessToken string
	fcmTokenExp    time.Time
}

func NewDispatcher(cfg *config.Config, devSvc *devices.Service) *Dispatcher {
	d := &Dispatcher{
		devices:    devSvc,
		httpClient: &http.Client{Timeout: 10 * time.Second},
	}

	if cfg.APNsKeyFile != "" && cfg.APNsTeamID != "" && cfg.APNsKeyID != "" {
		if key, err := loadECDSAKey(cfg.APNsKeyFile); err != nil {
			slog.Warn("APNs disabled: failed to load .p8 key", "error", err)
		} else {
			d.apnsKey = key
			d.apnsTeamID = cfg.APNsTeamID
			d.apnsKeyID = cfg.APNsKeyID
			d.apnsBundleID = cfg.APNsBundleID
			if cfg.APNsProduction {
				d.apnsBaseURL = "https://api.push.apple.com"
			} else {
				d.apnsBaseURL = "https://api.sandbox.push.apple.com"
			}
			slog.Info("APNs push notifications enabled", "production", cfg.APNsProduction)
		}
	} else {
		slog.Info("APNs credentials not configured; iOS push will rely on WebSocket fallback")
	}

	if cfg.FCMCredentialsFile != "" && cfg.FCMProjectID != "" {
		if email, key, tokenURI, err := loadFCMServiceAccount(cfg.FCMCredentialsFile); err != nil {
			slog.Warn("FCM disabled: failed to load service account", "error", err)
		} else {
			d.fcmClientEmail = email
			d.fcmKey = key
			d.fcmProjectID = cfg.FCMProjectID
			d.fcmTokenURL = tokenURI
			slog.Info("FCM HTTP v1 push notifications enabled", "project", cfg.FCMProjectID)
		}
	} else {
		slog.Info("FCM credentials not configured; Android push will rely on WebSocket fallback")
	}

	return d
}

func (d *Dispatcher) APNsEnabled() bool {
	return d != nil && d.apnsKey != nil
}

func (d *Dispatcher) FCMEnabled() bool {
	return d != nil && d.fcmKey != nil
}

func (d *Dispatcher) SendToUsers(ctx context.Context, userIDs []uuid.UUID, msg PushMessage) {
	if len(userIDs) == 0 || (d.apnsKey == nil && d.fcmKey == nil) {
		return
	}
	tokens, err := d.devices.GetPushTokensForUsers(ctx, userIDs)
	if err != nil {
		slog.Error("fetch push tokens failed", "error", err)
		return
	}
	for _, pt := range tokens {
		switch pt.Platform {
		case "ios":
			if d.apnsKey != nil {
				go func(tok string) {
					if err := d.sendAPNs(context.Background(), tok, msg); err != nil {
						slog.Warn("APNs delivery failed", "error", err)
					}
				}(pt.Token)
			}
		case "android":
			if d.fcmKey != nil {
				go func(tok string) {
					if err := d.sendFCM(context.Background(), tok, msg); err != nil {
						slog.Warn("FCM delivery failed", "error", err)
					}
				}(pt.Token)
			}
		}
	}
}

func (d *Dispatcher) getAPNsToken() (string, error) {
	d.apnsMu.Lock()
	defer d.apnsMu.Unlock()
	now := time.Now().UTC()
	if d.apnsJWT != "" && now.Before(d.apnsJWTExpires) {
		return d.apnsJWT, nil
	}
	t := jwt.NewWithClaims(jwt.SigningMethodES256, jwt.MapClaims{
		"iss": d.apnsTeamID,
		"iat": now.Unix(),
	})
	t.Header["kid"] = d.apnsKeyID
	signed, err := t.SignedString(d.apnsKey)
	if err != nil {
		return "", err
	}
	d.apnsJWT = signed
	d.apnsJWTExpires = now.Add(45 * time.Minute)
	return signed, nil
}

func (d *Dispatcher) sendAPNs(ctx context.Context, deviceToken string, msg PushMessage) error {
	payload := map[string]any{
		"aps": map[string]any{
			"alert": map[string]string{
				"title": msg.Title,
				"body":  msg.Body,
			},
			"sound": "default",
		},
	}
	for k, v := range msg.Data {
		payload[k] = v
	}
	return d.postAPNs(ctx, deviceToken, "alert", d.apnsBundleID, payload)
}

var (
	ErrLocationPushRejected = errors.New("APNs location push rejected")
	ErrInvalidLocationToken = fmt.Errorf("%w: invalid token", ErrLocationPushRejected)
	ErrInvalidPushToken     = errors.New("APNs device push token invalid")
)

func (d *Dispatcher) RequestLocation(ctx context.Context, token string, requestID uuid.UUID) error {
	return d.postAPNs(ctx, token, "location", d.apnsBundleID+".location-query", map[string]any{
		"aps": map[string]any{}, "request_id": requestID,
	})
}

// RequestLocationBackground wakes a suspended iOS host app via a silent background APNs push
// when a dedicated Location Push Service Extension token is not available.
func (d *Dispatcher) RequestLocationBackground(ctx context.Context, token string, requestID uuid.UUID) error {
	return d.postAPNs(ctx, token, "background", d.apnsBundleID, map[string]any{
		"aps":        map[string]any{"content-available": 1},
		"type":       "location.request",
		"request_id": requestID,
	})
}

func (d *Dispatcher) postAPNs(ctx context.Context, deviceToken, pushType, topic string, payload map[string]any) error {
	bearer, err := d.getAPNsToken()
	if err != nil {
		return err
	}
	body, err := json.Marshal(payload)
	if err != nil {
		return err
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, d.apnsBaseURL+"/3/device/"+deviceToken, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "bearer "+bearer)
	req.Header.Set("apns-topic", topic)
	req.Header.Set("apns-push-type", pushType)
	switch pushType {
	case "location":
		req.Header.Set("apns-expiration", "0")
		req.Header.Set("apns-priority", "10")
	case "background":
		// Priority 5 background wakes are power-coalesced across cellular/Wi-Fi sleep cycles;
		// keep the latest collapsed wake alive for 5 minutes so APNs does not drop it mid-sleep.
		req.Header.Set("apns-expiration", strconv.FormatInt(time.Now().Add(5*time.Minute).Unix(), 10))
		req.Header.Set("apns-priority", "5")
		req.Header.Set("apns-collapse-id", "sanka-location-refresh")
	default:
		req.Header.Set("apns-priority", "10")
	}

	resp, err := d.httpClient.Do(req)
	if err != nil {
		return errors.New("APNs transport failed")
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		var rejection struct{ Reason string }
		_ = json.NewDecoder(resp.Body).Decode(&rejection)
		invalidTok := resp.StatusCode == http.StatusGone ||
			rejection.Reason == "BadDeviceToken" ||
			rejection.Reason == "Unregistered" ||
			rejection.Reason == "DeviceTokenNotForTopic"
		if pushType == "location" {
			if invalidTok {
				return ErrInvalidLocationToken
			}
			return fmt.Errorf("%w: status %d (%s)", ErrLocationPushRejected, resp.StatusCode, rejection.Reason)
		}
		if invalidTok {
			return fmt.Errorf("%w: status %d (%s)", ErrInvalidPushToken, resp.StatusCode, rejection.Reason)
		}
		return fmt.Errorf("apns status %d (%s)", resp.StatusCode, rejection.Reason)
	}
	return nil
}

func (d *Dispatcher) getFCMAccessToken(ctx context.Context) (string, error) {
	d.fcmMu.Lock()
	defer d.fcmMu.Unlock()
	now := time.Now().UTC()
	if d.fcmAccessToken != "" && now.Before(d.fcmTokenExp) {
		return d.fcmAccessToken, nil
	}
	assertion := jwt.NewWithClaims(jwt.SigningMethodRS256, jwt.MapClaims{
		"iss":   d.fcmClientEmail,
		"scope": "https://www.googleapis.com/auth/firebase.messaging",
		"aud":   d.fcmTokenURL,
		"iat":   now.Unix(),
		"exp":   now.Add(55 * time.Minute).Unix(),
	})
	signed, err := assertion.SignedString(d.fcmKey)
	if err != nil {
		return "", err
	}

	form := url.Values{
		"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"},
		"assertion":  {signed},
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, d.fcmTokenURL, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")

	resp, err := d.httpClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return "", fmt.Errorf("oauth token exchange status %d", resp.StatusCode)
	}
	var parsed struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int    `json:"expires_in"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&parsed); err != nil {
		return "", err
	}
	d.fcmAccessToken = parsed.AccessToken
	d.fcmTokenExp = now.Add(time.Duration(max(60, parsed.ExpiresIn-120)) * time.Second)
	return d.fcmAccessToken, nil
}

func (d *Dispatcher) sendFCM(ctx context.Context, deviceToken string, msg PushMessage) error {
	accessToken, err := d.getFCMAccessToken(ctx)
	if err != nil {
		return err
	}
	payload := map[string]any{
		"message": map[string]any{
			"token": deviceToken,
			"notification": map[string]string{
				"title": msg.Title,
				"body":  msg.Body,
			},
			"data": msg.Data,
			"android": map[string]any{
				"priority": "high",
			},
		},
	}
	body, _ := json.Marshal(payload)

	endpoint := fmt.Sprintf("https://fcm.googleapis.com/v1/projects/%s/messages:send", d.fcmProjectID)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+accessToken)
	req.Header.Set("Content-Type", "application/json")

	resp, err := d.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return fmt.Errorf("fcm status %d", resp.StatusCode)
	}
	return nil
}

func (d *Dispatcher) SendSilentFCM(ctx context.Context, deviceToken string, data map[string]string) error {
	accessToken, err := d.getFCMAccessToken(ctx)
	if err != nil {
		return err
	}
	payload := map[string]any{
		"message": map[string]any{
			"token": deviceToken,
			"data":  data,
			"android": map[string]any{
				"priority": "high",
				"ttl":      "30s",
			},
		},
	}
	body, _ := json.Marshal(payload)

	endpoint := fmt.Sprintf("https://fcm.googleapis.com/v1/projects/%s/messages:send", d.fcmProjectID)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+accessToken)
	req.Header.Set("Content-Type", "application/json")

	resp, err := d.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode >= 300 {
		return fmt.Errorf("fcm status %d", resp.StatusCode)
	}
	return nil
}

func loadECDSAKey(path string) (*ecdsa.PrivateKey, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	block, _ := pem.Decode(raw)
	if block == nil {
		return nil, fmt.Errorf("invalid PEM file")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, err
	}
	key, ok := parsed.(*ecdsa.PrivateKey)
	if !ok {
		return nil, fmt.Errorf("expected ECDSA private key")
	}
	return key, nil
}

func loadFCMServiceAccount(path string) (string, *rsa.PrivateKey, string, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return "", nil, "", err
	}
	var sa struct {
		ClientEmail string `json:"client_email"`
		PrivateKey  string `json:"private_key"`
		TokenURI    string `json:"token_uri"`
	}
	if err := json.Unmarshal(raw, &sa); err != nil {
		return "", nil, "", err
	}
	block, _ := pem.Decode([]byte(sa.PrivateKey))
	if block == nil {
		return "", nil, "", fmt.Errorf("invalid private_key PEM")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return "", nil, "", err
	}
	key, ok := parsed.(*rsa.PrivateKey)
	if !ok {
		return "", nil, "", fmt.Errorf("expected RSA private key")
	}
	if sa.TokenURI == "" {
		sa.TokenURI = "https://oauth2.googleapis.com/token"
	}
	return sa.ClientEmail, key, sa.TokenURI, nil
}
