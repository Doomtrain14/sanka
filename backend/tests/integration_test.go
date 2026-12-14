package tests

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/api"
	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/config"
	"github.com/Doomtrain14/sanka/backend/internal/db"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/groups"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/Doomtrain14/sanka/backend/internal/realtime"
)

// TestZeroTrustAdminPrivacyAndCoreFlows exercises the full HTTP API against PostGIS.
// Set TEST_DATABASE_URL (used automatically in GitHub Actions backend.yml).
func TestZeroTrustAdminPrivacyAndCoreFlows(t *testing.T) {
	dsn := os.Getenv("TEST_DATABASE_URL")
	if dsn == "" {
		t.Skip("TEST_DATABASE_URL not set; skipping PostGIS integration test")
	}

	ctx := context.Background()
	pool, err := db.Connect(ctx, dsn)
	if err != nil {
		t.Fatalf("connect db: %v", err)
	}
	defer pool.Close()

	if err := db.RunMigrations(ctx, pool); err != nil {
		t.Fatalf("run migrations: %v", err)
	}
	// Clean tables for repeatable test runs
	_, err = pool.Exec(ctx, `TRUNCATE users, groups, bubbles CASCADE`)
	if err != nil {
		t.Fatalf("truncate tables: %v", err)
	}

	cfg := &config.Config{
		PublicBaseURL: "https://sanka.test",
		JWTSecret:     "integration-test-jwt-secret-key-0123456789",
	}
	privSvc := privacy.NewService(pool)
	authSvc := auth.NewService(pool, cfg.JWTSecret, time.Hour, 24*time.Hour, cfg.PublicBaseURL)
	grpSvc := groups.NewService(pool)
	devSvc := devices.NewService(pool)
	locSvc := locations.NewService(pool, privSvc)
	bubSvc := bubbles.NewService(pool, privSvc)
	hub := realtime.NewHub(nil)
	notifier := notify.NewDispatcher(cfg, devSvc)
	ts := httptest.NewServer(api.NewServer(authSvc, privSvc, grpSvc, locSvc, bubSvc, devSvc, hub, notifier).Router())
	defer ts.Close()

	// 1. Verify system starts uninitialized
	var statusResp struct {
		Initialized bool `json:"initialized"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/system/status", "", nil, http.StatusOK, &statusResp)
	if statusResp.Initialized {
		t.Fatalf("expected initialized=false before first admin")
	}

	// 2. First user becomes Admin
	var adminPair auth.TokenPair
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/bootstrap-admin", "", map[string]any{
		"username": "bossadmin", "display_name": "Admin User", "password": "Password123!", "device_id": "adm-1",
	}, http.StatusCreated, &adminPair)
	if adminPair.User.Role != "admin" {
		t.Fatalf("expected first user role='admin', got %q", adminPair.User.Role)
	}

	// 3. Second bootstrap attempt must fail with 403
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/bootstrap-admin", "", map[string]any{
		"username": "attacker", "display_name": "Attacker", "password": "Password123!",
	}, http.StatusForbidden, nil)

	// 4. Admin creates user creation links for Alice and Bob
	var invAlice, invBob auth.Invite
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Alice", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &invAlice)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Bob", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &invBob)

	// 5. Alice & Bob register via full invite URL and unhyphenated short code (both must work cleanly)
	var alicePair, bobPair auth.TokenPair
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/register-invite", "", map[string]any{
		"token": invAlice.InviteURL, "username": "alice", "display_name": "Alice", "password": "Password123!", "device_id": "alice-ios",
	}, http.StatusCreated, &alicePair)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/register-invite", "", map[string]any{
		"token": invBob.ShortCode, "username": "bob", "display_name": "Bob", "password": "Password123!", "device_id": "bob-android",
	}, http.StatusCreated, &bobPair)

	// Verify web invite page renders real sanka:// deep link (not #ZgotmplZ)
	webResp, err := ts.Client().Get(ts.URL + "/invite/" + invAlice.Token)
	if err != nil || webResp.StatusCode != http.StatusOK {
		t.Fatalf("web invite page failed: err=%v", err)
	}
	var webBuf bytes.Buffer
	_, _ = webBuf.ReadFrom(webResp.Body)
	webResp.Body.Close()
	if bytes.Contains(webBuf.Bytes(), []byte("ZgotmplZ")) || !bytes.Contains(webBuf.Bytes(), []byte("sanka://invite/")) {
		t.Fatalf("web invite page deep link was sanitized or missing")
	}

	// Verify PUT /me/device accepts empty user_id & updated_at strings (Android client compatibility)
	doJSON(t, ts.Client(), http.MethodPut, ts.URL+"/api/v1/me/device", bobPair.AccessToken, map[string]any{
		"user_id": "", "updated_at": "", "device_id": "bob-android", "device_model": "Pixel 9",
		"os_name": "Android", "os_version": "15", "battery_level": 76, "network_type": "wifi",
	}, http.StatusOK, nil)

	// Single-use invite reuse must fail
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/register-invite", "", map[string]any{
		"token": invAlice.Token, "username": "alice2", "display_name": "Alice2", "password": "Password123!",
	}, http.StatusForbidden, nil)

	// 6. Alice creates a PRIVATE group and invites Bob (NOT the Admin!)
	var privGroup groups.Group
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups", alicePair.AccessToken, map[string]any{
		"name": "Weekend Roadtrip", "icon": "car", "accent_color": "#4F46E5",
	}, http.StatusCreated, &privGroup)

	var grpInv groups.GroupInvite
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/invites", alicePair.AccessToken, map[string]any{
		"username": "bob",
	}, http.StatusCreated, &grpInv)

	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/group-invites/"+grpInv.ID.String()+"/respond", bobPair.AccessToken, map[string]any{
		"accept": true, "sharing_enabled": true,
	}, http.StatusOK, nil)

	// 7. Bob creates a Bubble Map Space ("Coffee Shop") and Alice uploads walking + driving points + device status
	var bubble bubbles.Bubble
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/bubbles", bobPair.AccessToken, map[string]any{
		"scope": "personal", "name": "Coffee Shop", "center_lat": 14.6015, "center_lng": 120.9842, "radius_m": 150,
	}, http.StatusCreated, &bubble)

	now := time.Now().UTC().Add(-10 * time.Minute)
	// First point outside bubble sets baseline
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/locations/batch", alicePair.AccessToken, map[string]any{
		"device": map[string]any{
			"device_id": "alice-ios", "device_model": "iPhone 16 Pro", "os_name": "iOS", "os_version": "18.2",
			"battery_level": 82, "is_charging": false, "network_type": "wifi", "location_permission": "always",
		},
		"points": []map[string]any{
			{"latitude": 14.5950, "longitude": 120.9842, "accuracy_m": 8, "speed_mps": 1.4, "activity_type": "walking", "recorded_at": now},
		},
	}, http.StatusOK, nil)

	// Second batch walks & drives straight into Bob's Coffee Shop bubble -> triggers arrival alert!
	var ingestResp struct {
		Accepted        int `json:"accepted"`
		BubblesNotified int `json:"bubbles_notified"`
	}
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/locations/batch", alicePair.AccessToken, map[string]any{
		"points": []map[string]any{
			{"latitude": 14.5980, "longitude": 120.9842, "accuracy_m": 8, "speed_mps": 12.0, "activity_type": "driving", "recorded_at": now.Add(2 * time.Minute)},
			{"latitude": 14.6015, "longitude": 120.9842, "accuracy_m": 8, "speed_mps": 1.2, "activity_type": "walking", "recorded_at": now.Add(4 * time.Minute)},
		},
	}, http.StatusOK, &ingestResp)
	if ingestResp.BubblesNotified != 1 {
		t.Fatalf("expected 1 bubble trigger for Bob, got %d", ingestResp.BubblesNotified)
	}

	// 8. ZERO-TRUST ADMIN PRIVACY CHECK:
	// Admin MUST receive 403 Forbidden for Alice's private group live view AND Alice's path history!
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/live", adminPair.AccessToken, nil, http.StatusForbidden, nil)
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/members/"+alicePair.User.ID.String()+"/history", adminPair.AccessToken, nil, http.StatusForbidden, nil)

	// 8b. Profile picture upload & retrieval for PhotoPins
	// Minimal valid 1x1 PNG bytes
	png1x1 := []byte{
		0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D,
		0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
		0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4, 0x89, 0x00, 0x00, 0x00,
		0x0A, 0x49, 0x44, 0x41, 0x54, 0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00,
		0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4, 0x00, 0x00, 0x00, 0x00, 0x49,
		0x45, 0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82,
	}
	avReq, _ := http.NewRequest(http.MethodPut, ts.URL+"/api/v1/me/avatar", bytes.NewReader(png1x1))
	avReq.Header.Set("Authorization", "Bearer "+alicePair.AccessToken)
	avReq.Header.Set("Content-Type", "image/png")
	avResp, err := ts.Client().Do(avReq)
	if err != nil || avResp.StatusCode != http.StatusOK {
		t.Fatalf("upload avatar failed: err=%v status=%v", err, avResp)
	}
	var updatedAlice auth.User
	_ = json.NewDecoder(avResp.Body).Decode(&updatedAlice)
	avResp.Body.Close()
	if updatedAlice.AvatarURL == "" {
		t.Fatalf("expected non-empty avatar_url after upload")
	}
	getAvResp, err := ts.Client().Get(ts.URL + updatedAlice.AvatarURL)
	if err != nil || getAvResp.StatusCode != http.StatusOK || getAvResp.Header.Get("Content-Type") != "image/png" {
		t.Fatalf("fetch avatar failed: err=%v status=%v ct=%v", err, getAvResp.StatusCode, getAvResp.Header.Get("Content-Type"))
	}
	getAvResp.Body.Close()

	// 9. Authorized group member Bob CAN see Alice's live location, avatar_url (for PhotoPin), basic device info, and segmented walking/driving path
	var liveResp struct {
		Members []locations.GroupMemberLive `json:"members"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &liveResp)
	foundAlice := false
	for _, m := range liveResp.Members {
		if m.UserID == alicePair.User.ID {
			foundAlice = true
			if !m.SharingVisible || m.Location == nil || m.Device == nil {
				t.Fatalf("expected Bob to see Alice's location and device info, got %+v", m)
			}
			if m.AvatarURL != updatedAlice.AvatarURL {
				t.Fatalf("expected Bob to see Alice's avatar_url %q, got %q", updatedAlice.AvatarURL, m.AvatarURL)
			}
			if m.Device.BatteryLevel != 82 || m.Device.DeviceModel != "iPhone 16 Pro" {
				t.Fatalf("unexpected device telemetry: %+v", m.Device)
			}
		}
	}
	if !foundAlice {
		t.Fatalf("Alice missing from group live response")
	}

	// Alice can also remove her profile picture cleanly
	var clearedAlice auth.User
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/me/avatar", alicePair.AccessToken, nil, http.StatusOK, &clearedAlice)
	if clearedAlice.AvatarURL != "" {
		t.Fatalf("expected empty avatar_url after delete, got %q", clearedAlice.AvatarURL)
	}

	var histResp locations.MemberHistoryResponse
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/members/"+alicePair.User.ID.String()+"/history", bobPair.AccessToken, nil, http.StatusOK, &histResp)
	if len(histResp.Segments) < 2 {
		t.Fatalf("expected walking & driving segments in history, got %d", len(histResp.Segments))
	}

	// 10. Per-group sharing pause immediately hides Alice's location & device info from Bob
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/my-settings", alicePair.AccessToken, map[string]any{
		"sharing_enabled": false,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/members/"+alicePair.User.ID.String()+"/history", bobPair.AccessToken, nil, http.StatusForbidden, nil)

	// 11. Join codes: bare lowercase 8-char codes work and re-entering a code as an existing member never burns a use
	var famGroup groups.Group
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups", alicePair.AccessToken, map[string]any{
		"name": "Family", "icon": "family", "accent_color": "#0D9488",
	}, http.StatusCreated, &famGroup)
	var famCode groups.GroupInvite
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/invites", alicePair.AccessToken, map[string]any{
		"username": "", "ttl_hours": 24, "max_uses": 2,
	}, http.StatusCreated, &famCode)
	bareCode := strings.ToLower(strings.ReplaceAll(strings.TrimPrefix(famCode.JoinCode, "GRP-"), "-", ""))
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", bobPair.AccessToken, map[string]any{
		"join_code": bareCode, "sharing_enabled": true,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", bobPair.AccessToken, map[string]any{
		"join_code": famCode.JoinCode, "sharing_enabled": true,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", adminPair.AccessToken, map[string]any{
		"join_code": famCode.JoinCode, "sharing_enabled": true,
	}, http.StatusOK, nil)

	// 12. Rejected codes explain why: pasted share text works, used-up and unknown codes get specific errors
	var tripGroup groups.Group
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups", alicePair.AccessToken, map[string]any{
		"name": "Trip", "icon": "car", "accent_color": "#4F46E5",
	}, http.StatusCreated, &tripGroup)
	var tripCode groups.GroupInvite
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/"+tripGroup.ID.String()+"/invites", alicePair.AccessToken, map[string]any{
		"username": "", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &tripCode)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", bobPair.AccessToken, map[string]any{
		"join_code": "Join my private Sanka group 'Trip' using code: " + tripCode.JoinCode, "sharing_enabled": true,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", adminPair.AccessToken, map[string]any{
		"join_code": tripCode.JoinCode, "sharing_enabled": true,
	}, http.StatusConflict, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/join-code", adminPair.AccessToken, map[string]any{
		"join_code": "GRP-ZZZZ-ZZZZ", "sharing_enabled": true,
	}, http.StatusNotFound, nil)
}

func doJSON(t *testing.T, client *http.Client, method, url, bearer string, body any, wantStatus int, out any) {
	t.Helper()
	var reader *bytes.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			t.Fatalf("marshal body: %v", err)
		}
		reader = bytes.NewReader(b)
	} else {
		reader = bytes.NewReader(nil)
	}
	req, err := http.NewRequest(method, url, reader)
	if err != nil {
		t.Fatalf("new request: %v", err)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if bearer != "" {
		req.Header.Set("Authorization", "Bearer "+bearer)
	}
	resp, err := client.Do(req)
	if err != nil {
		t.Fatalf("%s %s failed: %v", method, url, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != wantStatus {
		var raw bytes.Buffer
		_, _ = raw.ReadFrom(resp.Body)
		t.Fatalf("%s %s: expected status %d, got %d: %s", method, url, wantStatus, resp.StatusCode, raw.String())
	}
	if out != nil {
		if err := json.NewDecoder(resp.Body).Decode(out); err != nil {
			t.Fatalf("decode response: %v", err)
		}
	}
}
