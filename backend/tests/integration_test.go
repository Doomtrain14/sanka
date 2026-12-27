package tests

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/api"
	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/chat"
	"github.com/Doomtrain14/sanka/backend/internal/config"
	"github.com/Doomtrain14/sanka/backend/internal/db"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/groups"
	"github.com/Doomtrain14/sanka/backend/internal/inbox"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/Doomtrain14/sanka/backend/internal/realtime"
	"github.com/coder/websocket"
	"github.com/coder/websocket/wsjson"
	"github.com/google/uuid"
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
	ts := httptest.NewServer(api.NewServer(authSvc, privSvc, grpSvc, locSvc, bubSvc, devSvc, hub, notifier, inbox.NewService(pool), chat.NewService(pool)).Router())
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

	// Verify valid invite link serves personalized Open Graph / Twitter preview tags and real favicon.ico
	preInviteResp, err := ts.Client().Get(ts.URL + "/invite/" + invAlice.Token)
	if err != nil || preInviteResp.StatusCode != http.StatusOK {
		t.Fatalf("pre-registration web invite page failed: err=%v", err)
	}
	preInviteBytes, _ := io.ReadAll(preInviteResp.Body)
	preInviteResp.Body.Close()
	preInviteHTML := string(preInviteBytes)
	if !strings.Contains(preInviteHTML, `property="og:title" content="Admin User invited you to Sanka"`) ||
		!strings.Contains(preInviteHTML, `/static/og-image.png?v=`) ||
		!strings.Contains(preInviteHTML, `name="twitter:card" content="summary_large_image"`) {
		t.Fatalf("valid invite page missing personalized link preview tags")
	}

	favResp, err := ts.Client().Get(ts.URL + "/favicon.ico")
	if err != nil || favResp.StatusCode != http.StatusOK || favResp.Header.Get("Content-Type") != "image/x-icon" {
		t.Fatalf("GET /favicon.ico failed: err=%v resp=%v", err, favResp)
	}
	favResp.Body.Close()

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
			"device_id": "alice-ios", "device_model": "iPhone 16 Pro", "os_name": "iOS", "os_version": "18.2", "app_version": "0.1.43",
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
			if m.AppVersion != "0.1.43" || m.Device.BatteryLevel != 82 || m.Device.DeviceModel != "iPhone 16 Pro" || m.Device.AppVersion != "0.1.43" {
				t.Fatalf("unexpected device telemetry: app=%q device=%+v", m.AppVersion, m.Device)
			}
		}
	}
	if !foundAlice {
		t.Fatalf("Alice missing from group live response")
	}
	checkMemberVersion := func(want string) {
		t.Helper()
		var detail groups.GroupDetail
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String(), bobPair.AccessToken, nil, http.StatusOK, &detail)
		for _, member := range detail.Members {
			if member.UserID == alicePair.User.ID && member.AppVersion == want {
				return
			}
		}
		t.Fatalf("expected Alice's visible app version to be %q, got %+v", want, detail.Members)
	}
	checkMemberVersion("0.1.43")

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
	if len(histResp.Timeline) == 0 {
		t.Fatalf("expected history grouped into a timeline of stays and journeys")
	}
	for _, e := range histResp.Timeline {
		for _, idx := range e.Segments {
			if idx < 0 || idx >= len(histResp.Segments) {
				t.Fatalf("timeline entry points at missing segment %d", idx)
			}
		}
	}

	connect := func(t *testing.T, pair auth.TokenPair, id string) *websocket.Conn {
		t.Helper()
		socket, _, err := websocket.Dial(ctx, "ws"+strings.TrimPrefix(ts.URL, "http")+"/api/v1/ws", &websocket.DialOptions{
			HTTPHeader: http.Header{"Authorization": {"Bearer " + pair.AccessToken}, "X-Sanka-Device-Id": {id}},
		})
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { socket.CloseNow() })
		return socket
	}
	t.Run("OneTimeLocationRefresh", func(t *testing.T) {
		refresh := ts.URL + "/api/v1/groups/" + privGroup.ID.String() + "/refresh"
		device := ts.URL + "/api/v1/me/location-refresh"
		answer := ts.URL + "/api/v1/location-refresh/"
		credential := strings.Repeat("ab", 32)
		manual := map[string]string{"trigger": "manual"}
		member := map[string]string{"trigger": "member", "member_id": alicePair.User.ID.String()}
		registration := map[string]string{"device_id": "alice-ios", "credential": credential}
		expectEvent := func(socket *websocket.Conn, kind, key, value string) {
			t.Helper()
			readCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
			defer cancel()
			var event struct {
				Type    string            `json:"type"`
				Payload map[string]string `json:"payload"`
			}
			if err := wsjson.Read(readCtx, socket, &event); err != nil {
				t.Fatal(err)
			}
			if event.Type != kind || len(event.Payload) != 1 || event.Payload[key] != value {
				t.Fatalf("unexpected %s event", kind)
			}
		}
		phone := connect(t, alicePair, "alice-ios")
		viewer := connect(t, bobPair, "bob-android")
		pending := func() string {
			t.Helper()
			var id string
			if err := pool.QueryRow(ctx, `SELECT COALESCE(request_id::text,'') FROM location_refresh_devices
				WHERE user_id=$1 AND device_id='alice-ios'`, alicePair.User.ID).Scan(&id); err != nil {
				t.Fatal(err)
			}
			return id
		}
		exec := func(sql string) {
			t.Helper()
			if _, err := pool.Exec(ctx, sql, alicePair.User.ID); err != nil {
				t.Fatal(err)
			}
		}
		doJSON(t, ts.Client(), http.MethodPut, device, bobPair.AccessToken, registration, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodPut, device, alicePair.AccessToken, registration, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodPost, refresh, adminPair.AccessToken, manual, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodPost, refresh, alicePair.AccessToken, manual, http.StatusAccepted, nil)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, map[string]string{
			"trigger": "member", "member_id": adminPair.User.ID.String(),
		}, http.StatusAccepted, nil)
		exec(`UPDATE user_latest_locations SET recorded_at=NOW()-INTERVAL '29 seconds' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, member, http.StatusAccepted, nil)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, manual, http.StatusAccepted, nil)
		exec(`UPDATE user_latest_locations SET recorded_at=NOW()-INTERVAL '119 seconds' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, map[string]string{"trigger": "map"}, http.StatusAccepted, nil)
		if pending() != "" {
			t.Fatal("self or fresh map triggered a request")
		}
		exec(`UPDATE user_latest_locations SET recorded_at=NOW()-INTERVAL '120 seconds' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, map[string]string{"trigger": "map"}, http.StatusAccepted, nil)
		id := pending()
		if id == "" {
			t.Fatal("missing location request")
		}
		expectEvent(phone, "location.request", "request_id", id)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, manual, http.StatusAccepted, nil)
		if pending() != id {
			t.Fatal("manual refresh bypassed cooldown")
		}
		check := map[string]string{"request_id": id}
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", strings.Repeat("cd", 32), check, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusOK, nil)
		at := time.Now().UTC()
		point := map[string]any{"latitude": 14.609, "longitude": 120.9842, "accuracy_m": 7, "activity_type": "unknown", "recorded_at": now}
		report := map[string]any{"request_id": id, "point": point, "battery": map[string]any{
			"battery_level": 71, "is_charging": true, "recorded_at": at,
		}}
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, report, http.StatusBadRequest, nil)
		point["recorded_at"] = at.Add(-5 * time.Second)
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, report, http.StatusOK, nil)
		expectEvent(viewer, "member.location", "user_id", alicePair.User.ID.String())
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, report, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &liveResp)
		var updated bool
		for _, m := range liveResp.Members {
			if m.UserID == alicePair.User.ID && m.Location != nil && m.Device != nil {
				updated = m.Location.Latitude == 14.609 && m.Location.ActivityRecordedAt != nil &&
					m.Location.ActivityRecordedAt.Before(m.Location.RecordedAt) && m.Device.BatteryRecordedAt != nil &&
					m.Device.BatteryLevel == 71 && m.Device.IsCharging
			}
		}
		var points, alerts int
		if err := pool.QueryRow(ctx, `SELECT (SELECT count(*) FROM location_points WHERE user_id=$1),
			(SELECT count(*) FROM bubble_events)`, alicePair.User.ID).Scan(&points, &alerts); err != nil {
			t.Fatal(err)
		}
		if !updated || points != 3 || alerts != 1 {
			t.Fatalf("expected only a live change: updated=%t points=%d alerts=%d", updated, points, alerts)
		}
		if _, _, err := locSvc.IngestBatch(ctx, alicePair.User.ID, []locations.PointInput{
			{Latitude: 14.605, Longitude: 120.9842, AccuracyM: 8, RecordedAt: at.Add(-time.Minute)},
		}); err != nil {
			t.Fatal(err)
		}
		locationTime := func() time.Time {
			t.Helper()
			var recorded time.Time
			if err := pool.QueryRow(ctx, `SELECT recorded_at FROM user_latest_locations WHERE user_id=$1`, alicePair.User.ID).Scan(&recorded); err != nil {
				t.Fatal(err)
			}
			return recorded
		}
		if locationTime().Before(at.Add(-5 * time.Second).Truncate(time.Microsecond)) {
			t.Fatal("delayed history upload replaced the requested fix")
		}
		exec(`UPDATE user_latest_locations SET recorded_at=NOW()-INTERVAL '30 seconds' WHERE user_id=$1`)
		exec(`UPDATE location_refresh_devices SET requested_at=NOW()-INTERVAL '89 seconds' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, manual, http.StatusAccepted, nil)
		if pending() != "" {
			t.Fatal("cooldown ended early")
		}
		exec(`UPDATE location_refresh_devices SET requested_at=NOW()-INTERVAL '90 seconds' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, manual, http.StatusAccepted, nil)
		if check["request_id"] = pending(); check["request_id"] == "" {
			t.Fatal("cooldown did not end")
		}
		before := locationTime()
		battery := map[string]any{"request_id": check["request_id"], "battery": map[string]any{
			"battery_level": 68, "is_charging": false, "recorded_at": time.Now().UTC(),
		}}
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, battery, http.StatusOK, nil)
		expectEvent(viewer, "member.device", "user_id", alicePair.User.ID.String())
		if !before.Equal(locationTime()) {
			t.Fatal("battery-only update changed the location time")
		}
		exec(`UPDATE location_refresh_devices SET requested_at=NULL WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, refresh, bobPair.AccessToken, member, http.StatusAccepted, nil)
		check["request_id"] = pending()
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusOK, nil)
		report["request_id"] = check["request_id"]
		exec(`UPDATE group_members SET sharing_enabled=false WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, report, http.StatusForbidden, nil)
		exec(`UPDATE group_members SET sharing_enabled=true WHERE user_id=$1`)
		exec(`UPDATE users SET sharing_paused_until=NOW()+INTERVAL '10 minutes' WHERE id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusForbidden, nil)
		exec(`UPDATE users SET sharing_paused_until=NULL WHERE id=$1`)
		exec(`UPDATE location_refresh_devices SET requested_at=NOW()-INTERVAL '2 minutes' WHERE user_id=$1`)
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusForbidden, nil)

		// A missing location and two simultaneous viewers in different shared groups
		// must produce exactly one request for the reporting phone, not the tablet.
		exec(`DELETE FROM user_latest_locations WHERE user_id=$1`)
		exec(`UPDATE location_refresh_devices SET requested_at=NULL, request_id=NULL WHERE user_id=$1`)
		exec(`INSERT INTO refresh_tokens (user_id,token_hash,device_id,expires_at) VALUES ($1,'tablet-test','tablet',NOW()+INTERVAL '1 day')`)
		doJSON(t, ts.Client(), http.MethodPut, device, alicePair.AccessToken, map[string]string{
			"device_id": "tablet", "credential": strings.Repeat("cd", 32),
		}, http.StatusOK, nil)
		var otherGroup uuid.UUID
		if err := pool.QueryRow(ctx, `INSERT INTO groups (name,created_by) VALUES ('Second group',$1) RETURNING id`, alicePair.User.ID).Scan(&otherGroup); err != nil {
			t.Fatal(err)
		}
		if _, err := pool.Exec(ctx, `INSERT INTO group_members (group_id,user_id,role) VALUES ($1,$2,'owner'),($1,$3,'member')`,
			otherGroup, alicePair.User.ID, adminPair.User.ID); err != nil {
			t.Fatal(err)
		}
		results := make(chan []locations.RefreshTarget, 2)
		request := func(viewerID, groupID uuid.UUID) {
			targets, err := locSvc.RequestRefresh(ctx, viewerID, groupID, nil, 2*time.Minute, false)
			if err != nil {
				t.Error(err)
			}
			results <- targets
		}
		go request(bobPair.User.ID, privGroup.ID)
		go request(adminPair.User.ID, otherGroup)
		targets := append(<-results, (<-results)...)
		if len(targets) != 1 || targets[0].DeviceID != "alice-ios" {
			t.Fatal("concurrent viewers did not select exactly one reporting installation")
		}
		check["request_id"] = pending()
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodPost, answer+"respond", credential, map[string]any{
			"request_id": check["request_id"], "point": map[string]any{
				"longitude": 120.9842, "accuracy_m": 5, "activity_type": "walking", "recorded_at": time.Now().UTC(),
			},
		}, http.StatusBadRequest, nil)
		doJSON(t, ts.Client(), http.MethodDelete, device, alicePair.AccessToken, registration, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodPost, answer+"check", credential, check, http.StatusForbidden, nil)
		if _, err := pool.Exec(ctx, `DELETE FROM groups WHERE id=$1`, otherGroup); err != nil {
			t.Fatal(err)
		}
		exec(`DELETE FROM refresh_tokens WHERE user_id=$1 AND device_id='tablet'`)
		if _, _, err := locSvc.IngestBatch(ctx, alicePair.User.ID, []locations.PointInput{
			{Latitude: 14.6015, Longitude: 120.9842, AccuracyM: 8, ActivityType: "walking", RecordedAt: at},
		}); err != nil {
			t.Fatal(err)
		}
	})

	// 10. Per-group sharing pause immediately hides Alice's location & device info from Bob (app version remains visible to group members)
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/my-settings", alicePair.AccessToken, map[string]any{
		"sharing_enabled": false,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/members/"+alicePair.User.ID.String()+"/history", bobPair.AccessToken, nil, http.StatusForbidden, nil)
	checkMemberVersion("0.1.43")
	var pausedLive struct {
		Members []locations.GroupMemberLive `json:"members"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+privGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &pausedLive)
	for _, m := range pausedLive.Members {
		if m.UserID == alicePair.User.ID {
			if m.SharingVisible || m.Location != nil || m.Device != nil || m.AppVersion != "0.1.43" {
				t.Fatalf("paused member must hide location/device while retaining app_version, got %+v", m)
			}
		}
	}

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

	// 13. Notification inbox keeps invites, joins and bubble alerts for offline devices
	type inboxResp struct {
		Notifications []inbox.Notification `json:"notifications"`
		UnreadCount   int                  `json:"unread_count"`
	}
	var bobInbox inboxResp
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/notifications", bobPair.AccessToken, nil, http.StatusOK, &bobInbox)
	sawInvite, sawBubble := false, false
	for _, n := range bobInbox.Notifications {
		switch n.Type {
		case inbox.TypeGroupInvite:
			sawInvite = true
			if !n.Read || n.Data["status"] != "accepted" || n.Data["group_name"] != "Weekend Roadtrip" {
				t.Fatalf("answered group invite should be read and resolved, got %+v", n)
			}
			if n.Actor == nil || n.Actor.UserID != alicePair.User.ID {
				t.Fatalf("group invite notification should name Alice as actor, got %+v", n.Actor)
			}
		case inbox.TypeBubbleAlert:
			sawBubble = true
		}
	}
	if !sawInvite || !sawBubble || bobInbox.UnreadCount < 1 {
		t.Fatalf("expected invite + unread bubble alert in Bob's inbox, got %+v", bobInbox)
	}
	var unreadResp struct {
		UnreadCount int `json:"unread_count"`
	}
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/notifications/read", bobPair.AccessToken, map[string]any{}, http.StatusOK, &unreadResp)
	if unreadResp.UnreadCount != 0 {
		t.Fatalf("expected 0 unread after mark-all-read, got %d", unreadResp.UnreadCount)
	}

	var aliceInbox inboxResp
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/notifications", alicePair.AccessToken, nil, http.StatusOK, &aliceInbox)
	var joinedNote *inbox.Notification
	for i := range aliceInbox.Notifications {
		n := aliceInbox.Notifications[i]
		if n.Type == inbox.TypeMemberJoined && n.Actor != nil && n.Actor.UserID == bobPair.User.ID {
			joinedNote = &n
			break
		}
	}
	if joinedNote == nil {
		t.Fatalf("expected Alice to be told Bob joined, got %+v", aliceInbox.Notifications)
	}
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/notifications/"+joinedNote.ID.String(), alicePair.AccessToken, nil, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/notifications/"+joinedNote.ID.String(), alicePair.AccessToken, nil, http.StatusNotFound, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/notifications/"+joinedNote.ID.String(), bobPair.AccessToken, nil, http.StatusNotFound, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/notifications?scope=all", bobPair.AccessToken, nil, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/notifications", bobPair.AccessToken, nil, http.StatusOK, &bobInbox)
	if len(bobInbox.Notifications) != 0 {
		t.Fatalf("expected empty inbox after clear, got %d", len(bobInbox.Notifications))
	}

	// 14. Direct chat between group mates: one thread per pair, idempotent sends, unread + read receipts
	var aliceThread, bobThread chat.Thread
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/chats", alicePair.AccessToken, map[string]any{
		"user_id": bobPair.User.ID.String(),
	}, http.StatusOK, &aliceThread)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/chats", bobPair.AccessToken, map[string]any{
		"user_id": alicePair.User.ID.String(),
	}, http.StatusOK, &bobThread)
	if aliceThread.ID != bobThread.ID || aliceThread.Peer.UserID != bobPair.User.ID || !aliceThread.CanSend {
		t.Fatalf("expected one shared sendable thread, got %+v vs %+v", aliceThread, bobThread)
	}
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/chats", alicePair.AccessToken, map[string]any{
		"user_id": alicePair.User.ID.String(),
	}, http.StatusBadRequest, nil)

	chatURL := ts.URL + "/api/v1/chats/" + aliceThread.ID.String()
	var m1, m1Retry chat.Message
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", alicePair.AccessToken, map[string]any{
		"body": "  On my way!  ", "client_id": "c-1",
	}, http.StatusCreated, &m1)
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", alicePair.AccessToken, map[string]any{
		"body": "On my way!", "client_id": "c-1",
	}, http.StatusOK, &m1Retry)
	if m1.Body != "On my way!" || m1Retry.ID != m1.ID {
		t.Fatalf("expected trimmed body and idempotent retry, got %+v / %+v", m1, m1Retry)
	}
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", alicePair.AccessToken, map[string]any{"body": "   "}, http.StatusBadRequest, nil)

	type chatList struct {
		Threads     []chat.Thread `json:"threads"`
		UnreadTotal int           `json:"unread_total"`
	}
	listChats := func(token string) chatList {
		t.Helper()
		var chats chatList
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/chats", token, nil, http.StatusOK, &chats)
		return chats
	}
	bobChats := listChats(bobPair.AccessToken)
	if bobChats.UnreadTotal != 1 || len(bobChats.Threads) != 4 || bobChats.Threads[0].LastMessage == nil || bobChats.Threads[0].LastMessage.Body != "On my way!" {
		t.Fatalf("expected Bob to have 1 unread message from Alice, got %+v", bobChats)
	}
	doJSON(t, ts.Client(), http.MethodPut, chatURL+"/mute", bobPair.AccessToken, map[string]bool{"muted": true}, http.StatusOK, nil)
	if muted := listChats(bobPair.AccessToken); !muted.Threads[0].Muted || muted.UnreadTotal != 1 {
		t.Fatalf("silent mode must preserve unread messages: %+v", muted)
	}
	doJSON(t, ts.Client(), http.MethodPut, chatURL+"/mute", bobPair.AccessToken, map[string]bool{"muted": false}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPut, chatURL+"/messages/"+m1.ID.String()+"/reaction", bobPair.AccessToken, map[string]string{"emoji": "👍"}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", bobPair.AccessToken, map[string]any{"body": "See you there"}, http.StatusCreated, nil)
	var page struct {
		Messages []chat.Message `json:"messages"`
	}
	doJSON(t, ts.Client(), http.MethodGet, chatURL+"/messages", bobPair.AccessToken, nil, http.StatusOK, &page)
	if len(page.Messages) != 2 || page.Messages[0].ID != m1.ID || page.Messages[1].Body != "See you there" ||
		len(page.Messages[0].Reactions) != 1 || page.Messages[0].Reactions[0].UserID != bobPair.User.ID {
		t.Fatalf("expected chronological 2-message history, got %+v", page.Messages)
	}
	doJSON(t, ts.Client(), http.MethodGet, chatURL+"/messages?after="+url.QueryEscape(m1.CreatedAt.Format(time.RFC3339Nano)), bobPair.AccessToken, nil, http.StatusOK, &page)
	if len(page.Messages) != 1 || page.Messages[0].Body != "See you there" {
		t.Fatalf("expected catch-up page with only the newer message, got %+v", page.Messages)
	}
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/read", bobPair.AccessToken, nil, http.StatusOK, nil)
	bobChats = listChats(bobPair.AccessToken)
	if bobChats.UnreadTotal != 0 {
		t.Fatalf("expected Bob unread=0 after reading, got %d", bobChats.UnreadTotal)
	}
	aliceChats := listChats(alicePair.AccessToken)
	if aliceChats.UnreadTotal != 1 || aliceChats.Threads[0].PeerLastReadAt == nil || aliceChats.Threads[0].Muted {
		t.Fatalf("expected Alice unread=1 with Bob's read receipt, got %+v", aliceChats)
	}
	// Outsiders cannot read the thread; only the author can delete a message
	doJSON(t, ts.Client(), http.MethodGet, chatURL+"/messages", adminPair.AccessToken, nil, http.StatusNotFound, nil)
	doJSON(t, ts.Client(), http.MethodDelete, chatURL+"/messages/"+m1.ID.String(), bobPair.AccessToken, nil, http.StatusNotFound, nil)
	doJSON(t, ts.Client(), http.MethodDelete, chatURL+"/messages/"+m1.ID.String(), alicePair.AccessToken, nil, http.StatusOK, nil)

	// Bob removes the conversation from his own inbox; Alice keeps it, and a new message brings it back for Bob with only new messages
	doJSON(t, ts.Client(), http.MethodDelete, chatURL, bobPair.AccessToken, nil, http.StatusOK, nil)
	bobChats = listChats(bobPair.AccessToken)
	for _, thread := range bobChats.Threads {
		if thread.GroupID == nil {
			t.Fatalf("expected Bob's cleared direct chat to disappear, got %+v", thread)
		}
	}
	aliceChats = listChats(alicePair.AccessToken)
	if len(aliceChats.Threads) == 0 || aliceChats.Threads[0].ID != aliceThread.ID {
		t.Fatalf("expected Alice to keep the conversation, got %+v", aliceChats.Threads)
	}
	doJSON(t, ts.Client(), http.MethodDelete, chatURL, adminPair.AccessToken, nil, http.StatusNotFound, nil)
	time.Sleep(10 * time.Millisecond)
	doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", alicePair.AccessToken, map[string]any{"body": "Still there?"}, http.StatusCreated, nil)
	bobChats = listChats(bobPair.AccessToken)
	if len(bobChats.Threads) != 4 || bobChats.Threads[0].ID != aliceThread.ID || bobChats.UnreadTotal != 1 {
		t.Fatalf("expected the chat to return for Bob with 1 unread, got %+v", bobChats)
	}
	doJSON(t, ts.Client(), http.MethodGet, chatURL+"/messages", bobPair.AccessToken, nil, http.StatusOK, &page)
	if len(page.Messages) != 1 || page.Messages[0].Body != "Still there?" {
		t.Fatalf("expected Bob to see only messages after clearing, got %+v", page.Messages)
	}

	t.Run("GroupChat", func(t *testing.T) {
		chats := ts.URL + "/api/v1/chats"
		var room chat.Thread
		doJSON(t, ts.Client(), http.MethodPost, chats, alicePair.AccessToken, map[string]any{"group_id": famGroup.ID}, http.StatusOK, &room)
		if room.GroupID == nil || *room.GroupID != famGroup.ID || room.Peer.DisplayName != famGroup.Name || !room.CanSend {
			t.Fatalf("wrong group chat: %+v", room)
		}
		for _, user := range []auth.TokenPair{bobPair, adminPair} {
			found := false
			for _, thread := range listChats(user.AccessToken).Threads {
				if thread.ID == room.ID && thread.LastMessage == nil {
					found = true
				}
			}
			if !found {
				t.Fatalf("missing empty family chat for %s", user.User.Username)
			}
		}
		doJSON(t, ts.Client(), http.MethodPost, chats, adminPair.AccessToken, map[string]any{"group_id": privGroup.ID}, http.StatusNotFound, nil)
		base := chats + "/" + room.ID.String()
		// Give Alice a profile photo so group chat messages carry sender_avatar_url and color.
		putAv, _ := http.NewRequest(http.MethodPut, ts.URL+"/api/v1/me/avatar", bytes.NewReader(png1x1))
		putAv.Header.Set("Authorization", "Bearer "+alicePair.AccessToken)
		putAv.Header.Set("Content-Type", "image/png")
		putAvResp, err := ts.Client().Do(putAv)
		if err != nil || putAvResp.StatusCode != http.StatusOK {
			t.Fatalf("re-upload alice avatar failed: %v", err)
		}
		var aliceWithPhoto auth.User
		_ = json.NewDecoder(putAvResp.Body).Decode(&aliceWithPhoto)
		putAvResp.Body.Close()

		doJSON(t, ts.Client(), http.MethodPut, base+"/mute", bobPair.AccessToken, map[string]bool{"muted": true}, http.StatusOK, nil)
		silent := connect(t, bobPair, "bob-android")
		audible := connect(t, adminPair, "adm-1")
		var msg chat.Message
		doJSON(t, ts.Client(), http.MethodPost, base+"/messages", alicePair.AccessToken, map[string]string{"body": "Everyone ready?"}, http.StatusCreated, &msg)
		if msg.SenderAvatarURL != aliceWithPhoto.AvatarURL || msg.SenderAvatarColor == "" {
			t.Fatalf("expected sender avatar metadata on sent group message, got %+v", msg)
		}
		for socket, wantMuted := range map[*websocket.Conn]bool{silent: true, audible: false} {
			var event struct {
				Type    string `json:"type"`
				Payload struct {
					GroupID uuid.UUID    `json:"group_id"`
					Muted   bool         `json:"muted"`
					Message chat.Message `json:"message"`
				} `json:"payload"`
			}
			readCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
			err := wsjson.Read(readCtx, socket, &event)
			cancel()
			if err != nil || event.Type != "chat.message" || event.Payload.GroupID != famGroup.ID ||
				event.Payload.Muted != wantMuted || event.Payload.Message.ID != msg.ID ||
				event.Payload.Message.SenderAvatarURL != aliceWithPhoto.AvatarURL {
				t.Fatalf("incorrect group message delivery: %+v, %v", event, err)
			}
		}
		recipients, err := chat.NewService(pool).Recipients(ctx, alicePair.User.ID, room.ID, &msg.CreatedAt)
		if err != nil || len(recipients.Alerts) != 1 || recipients.Alerts[0] != adminPair.User.ID ||
			len(recipients.Silent) != 1 || recipients.Silent[0] != bobPair.User.ID {
			t.Fatalf("incorrect push and silent recipients: %+v, %v", recipients, err)
		}
		bobRoom := listChats(bobPair.AccessToken).Threads[0]
		if bobRoom.ID != room.ID || !bobRoom.Muted || bobRoom.UnreadCount != 1 || bobRoom.LastMessage == nil ||
			bobRoom.LastMessage.SenderName != "Alice" || bobRoom.LastMessage.SenderAvatarURL != aliceWithPhoto.AvatarURL {
			t.Fatalf("missing group sender or unread in silent chat: %+v", bobRoom)
		}
		doJSON(t, ts.Client(), http.MethodGet, base+"/messages", bobPair.AccessToken, nil, http.StatusOK, &page)
		if len(page.Messages) != 1 || page.Messages[0].SenderAvatarURL != aliceWithPhoto.AvatarURL || page.Messages[0].SenderAvatarColor == "" {
			t.Fatalf("expected sender avatar metadata in group message history, got %+v", page.Messages)
		}
		// Reply to a message and share a location (with and without caption)
		var replyMsg chat.Message
		doJSON(t, ts.Client(), http.MethodPost, base+"/messages", bobPair.AccessToken, map[string]any{
			"body":        "On my way now",
			"reply_to_id": msg.ID.String(),
		}, http.StatusCreated, &replyMsg)
		if replyMsg.ReplyToID == nil || *replyMsg.ReplyToID != msg.ID || replyMsg.ReplyTo == nil || replyMsg.ReplyTo.SenderName != "Alice" || replyMsg.ReplyTo.Body != "Everyone ready?" {
			t.Fatalf("expected populated reply preview, got %+v", replyMsg)
		}
		// Cross-thread reply must be rejected
		doJSON(t, ts.Client(), http.MethodPost, chatURL+"/messages", bobPair.AccessToken, map[string]any{
			"body":        "Cross-thread reply",
			"reply_to_id": msg.ID.String(),
		}, http.StatusNotFound, nil)
		// Location-only message and invalid coordinates rejection
		var locMsg chat.Message
		doJSON(t, ts.Client(), http.MethodPost, base+"/messages", alicePair.AccessToken, map[string]any{
			"body": "",
			"location": map[string]any{
				"latitude":  14.5995,
				"longitude": 120.9842,
				"label":     "Meeting Point",
			},
		}, http.StatusCreated, &locMsg)
		if locMsg.Location == nil || locMsg.Location.Latitude != 14.5995 || locMsg.Location.Label != "Meeting Point" {
			t.Fatalf("expected shared location on message, got %+v", locMsg)
		}
		doJSON(t, ts.Client(), http.MethodPost, base+"/messages", alicePair.AccessToken, map[string]any{
			"body":     "",
			"location": map[string]any{"latitude": 95, "longitude": 120.98},
		}, http.StatusBadRequest, nil)
		doJSON(t, ts.Client(), http.MethodGet, base+"/messages", bobPair.AccessToken, nil, http.StatusOK, &page)
		if len(page.Messages) != 3 || page.Messages[1].ReplyTo == nil || page.Messages[2].Location == nil {
			t.Fatalf("expected reply and location in group history, got %+v", page.Messages)
		}
		reaction := base + "/messages/" + msg.ID.String() + "/reaction"
		react := func(token, emoji string, count int) {
			t.Helper()
			var result struct {
				Reactions []chat.Reaction `json:"reactions"`
			}
			doJSON(t, ts.Client(), http.MethodPut, reaction, token, map[string]string{"emoji": emoji}, http.StatusOK, &result)
			if result.Reactions == nil || len(result.Reactions) != count || (count == 1 && emoji != "" && result.Reactions[0].Emoji != emoji) {
				t.Fatalf("unexpected reactions after %q: %+v", emoji, result)
			}
		}
		react(bobPair.AccessToken, "👍", 1)
		react(bobPair.AccessToken, "❤️", 1)
		react(adminPair.AccessToken, "😂", 2)
		react(bobPair.AccessToken, "", 1)
		react(adminPair.AccessToken, "", 0)
		doJSON(t, ts.Client(), http.MethodPut, reaction, bobPair.AccessToken, map[string]string{"emoji": "invalid"}, http.StatusBadRequest, nil)
		doJSON(t, ts.Client(), http.MethodPut, chatURL+"/messages/"+msg.ID.String()+"/reaction", bobPair.AccessToken, map[string]string{"emoji": "👍"}, http.StatusNotFound, nil)
		doJSON(t, ts.Client(), http.MethodDelete, base, bobPair.AccessToken, nil, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodPut, reaction, bobPair.AccessToken, map[string]string{"emoji": "👍"}, http.StatusNotFound, nil)
		doJSON(t, ts.Client(), http.MethodGet, base+"/messages", bobPair.AccessToken, nil, http.StatusOK, &page)
		if len(page.Messages) != 0 {
			t.Fatal("cleared group messages reappeared")
		}
		doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/members/"+adminPair.User.ID.String(), alicePair.AccessToken, nil, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodGet, base+"/messages", adminPair.AccessToken, nil, http.StatusNotFound, nil)
		doJSON(t, ts.Client(), http.MethodPost, base+"/messages", adminPair.AccessToken, map[string]string{"body": "Not a member"}, http.StatusNotFound, nil)
		doJSON(t, ts.Client(), http.MethodPut, reaction, adminPair.AccessToken, map[string]string{"emoji": "👍"}, http.StatusNotFound, nil)
		doJSON(t, ts.Client(), http.MethodPut, base+"/mute", adminPair.AccessToken, map[string]bool{"muted": true}, http.StatusNotFound, nil)
		var rejoin groups.GroupInvite
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/invites", alicePair.AccessToken,
			map[string]any{"username": adminPair.User.Username}, http.StatusCreated, &rejoin)
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/group-invites/"+rejoin.ID.String()+"/respond", adminPair.AccessToken,
			map[string]bool{"accept": true}, http.StatusOK, nil)
		var rejoined chat.Thread
		doJSON(t, ts.Client(), http.MethodGet, base, adminPair.AccessToken, nil, http.StatusOK, &rejoined)
		if rejoined.LastMessage != nil || rejoined.UnreadCount != 0 {
			t.Fatal("messages before rejoining appeared in the group chat preview")
		}
		doJSON(t, ts.Client(), http.MethodGet, base+"/messages", adminPair.AccessToken, nil, http.StatusOK, &page)
		if len(page.Messages) != 0 {
			t.Fatal("messages before rejoining appeared in group history")
		}
	})
	// 15. Admin user-creation invites: delete one, clear used/expired, clear all
	var invCarol, invSpare, invDave auth.Invite
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Carol", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &invCarol)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Spare", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &invSpare)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Dave", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, &invDave)
	var carolPair auth.TokenPair
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/register-invite", "", map[string]any{
		"token": invCarol.ShortCode, "username": "carol", "display_name": "Carol", "password": "Password123!",
	}, http.StatusCreated, &carolPair)
	// Carol shares no group with Alice, so a chat cannot be started
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/chats", alicePair.AccessToken, map[string]any{
		"user_id": carolPair.User.ID.String(),
	}, http.StatusForbidden, nil)
	var contacts struct {
		Contacts []chat.Peer `json:"contacts"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/chats/contacts", alicePair.AccessToken, nil, http.StatusOK, &contacts)
	hasBob, hasCarol := false, false
	for _, c := range contacts.Contacts {
		hasBob = hasBob || c.UserID == bobPair.User.ID
		hasCarol = hasCarol || c.UserID == carolPair.User.ID
	}
	if !hasBob || hasCarol {
		t.Fatalf("expected Alice's contacts to include Bob but not Carol, got %+v", contacts.Contacts)
	}

	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites/"+invSpare.ID.String()+"/revoke", adminPair.AccessToken, nil, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/invites", bobPair.AccessToken, nil, http.StatusForbidden, nil)
	var cleared struct {
		Deleted int `json:"deleted"`
	}
	// Alice, Bob and Carol links are used up and Spare is revoked; Dave stays
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/invites?scope=inactive", adminPair.AccessToken, nil, http.StatusOK, &cleared)
	if cleared.Deleted != 4 {
		t.Fatalf("expected 4 inactive invites cleared, got %d", cleared.Deleted)
	}
	var invList struct {
		Invites []auth.Invite `json:"invites"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, nil, http.StatusOK, &invList)
	if len(invList.Invites) != 1 || invList.Invites[0].ID != invDave.ID {
		t.Fatalf("expected only Dave's active invite to remain, got %+v", invList.Invites)
	}
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/invites/"+invDave.ID.String(), adminPair.AccessToken, nil, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/invites/"+invDave.ID.String(), adminPair.AccessToken, nil, http.StatusNotFound, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/invites", adminPair.AccessToken, map[string]any{
		"label": "Eve", "ttl_hours": 24, "max_uses": 1,
	}, http.StatusCreated, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/invites?scope=all", adminPair.AccessToken, nil, http.StatusOK, &cleared)
	if cleared.Deleted != 1 {
		t.Fatalf("expected scope=all to delete the remaining invite, got %d", cleared.Deleted)
	}

	// Sharing a bubble: Bob moves his personal bubble to the roadtrip group; only its members see
	// it, only Bob may change who sees it, and only to a group he is in.
	visible := func(token string) bool {
		var list struct {
			Bubbles []bubbles.Bubble `json:"bubbles"`
		}
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/bubbles", token, nil, http.StatusOK, &list)
		for _, b := range list.Bubbles {
			if b.ID == bubble.ID {
				return true
			}
		}
		return false
	}
	if visible(alicePair.AccessToken) {
		t.Fatalf("a personal bubble must stay private to its owner")
	}
	var shared bubbles.Bubble
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/bubbles/"+bubble.ID.String(), bobPair.AccessToken, map[string]any{
		"scope": "group", "group_id": privGroup.ID.String(),
	}, http.StatusOK, &shared)
	if shared.Scope != "group" || shared.GroupID == nil || *shared.GroupID != privGroup.ID {
		t.Fatalf("expected the bubble to be shared with the roadtrip group, got %+v", shared)
	}
	if !visible(alicePair.AccessToken) || visible(adminPair.AccessToken) {
		t.Fatalf("a group bubble must be visible to the group's members only")
	}
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/bubbles/"+bubble.ID.String(), alicePair.AccessToken, map[string]any{
		"name": "Roadtrip Coffee",
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/bubbles/"+bubble.ID.String(), alicePair.AccessToken, map[string]any{
		"scope": "personal",
	}, http.StatusForbidden, nil)
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/bubbles/"+bubble.ID.String(), bobPair.AccessToken, map[string]any{
		"scope": "group", "group_id": "00000000-0000-0000-0000-000000000001",
	}, http.StatusForbidden, nil)
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/bubbles/"+bubble.ID.String(), bobPair.AccessToken, map[string]any{
		"scope": "personal",
	}, http.StatusOK, nil)
	if visible(alicePair.AccessToken) {
		t.Fatalf("a bubble made personal again must disappear for the group")
	}

	// Place lookups for points along a journey (no geocoder configured: nothing known, nothing pending).
	var lookup struct {
		Places  []any `json:"places"`
		Pending bool  `json:"pending"`
	}
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/places/lookup", bobPair.AccessToken, map[string]any{
		"points": []map[string]float64{{"lat": 14.6, "lng": 121.0}, {"lat": 14.61, "lng": 121.01}},
	}, http.StatusOK, &lookup)
	if len(lookup.Places) != 2 || lookup.Pending {
		t.Fatalf("expected one (empty) entry per point, got %+v", lookup)
	}
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/places/lookup", "", map[string]any{"points": []any{}}, http.StatusUnauthorized, nil)

	// 16. Public landing page (/), Admin web dashboard (/admin), zero-trust admin controls, audit logs & one-time username change
	noRedirectClient := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	rootResp, err := noRedirectClient.Get(ts.URL + "/")
	if err != nil {
		t.Fatalf("GET / failed: %v", err)
	}
	rootBodyBytes, _ := io.ReadAll(rootResp.Body)
	rootResp.Body.Close()
	if rootResp.StatusCode != http.StatusOK || !strings.Contains(string(rootBodyBytes), `href="/admin"`) {
		t.Fatalf("expected 200 landing page with /admin link at /, got %d", rootResp.StatusCode)
	}

	adminPageResp, err := ts.Client().Get(ts.URL + "/admin")
	if err != nil {
		t.Fatalf("GET /admin failed: %v", err)
	}
	adminPageResp.Body.Close()
	if adminPageResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for /admin, got %d", adminPageResp.StatusCode)
	}

	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/admin/overview", bobPair.AccessToken, nil, http.StatusForbidden, nil)
	var overview struct {
		Stats auth.AdminOverviewStats `json:"stats"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/admin/overview", adminPair.AccessToken, nil, http.StatusOK, &overview)
	if overview.Stats.TotalUsers != 4 || overview.Stats.AdminUsers != 1 || len(overview.Stats.Signups14d) != 14 {
		t.Fatalf("unexpected admin overview stats: %+v", overview.Stats)
	}

	// Admin directly creates a user & resets their password
	var createdByAdmin auth.AdminUserView
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/users", adminPair.AccessToken, map[string]any{
		"username": "dan_new", "display_name": "Dan", "password": "Password123!", "role": "member",
	}, http.StatusCreated, &createdByAdmin)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/admin/users/"+createdByAdmin.ID.String()+"/password", adminPair.AccessToken, map[string]any{
		"password": "NewPassword456!",
	}, http.StatusOK, nil)

	// One-time username change: first succeeds, second is forbidden
	var renamed auth.User
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/me/username", bobPair.AccessToken, map[string]any{
		"username": "bobby_new",
	}, http.StatusOK, &renamed)
	if renamed.Username != "bobby_new" || !renamed.UsernameChanged {
		t.Fatalf("expected username_changed=true and username=bobby_new, got %+v", renamed)
	}
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/me/username", bobPair.AccessToken, map[string]any{
		"username": "bobby_again",
	}, http.StatusForbidden, nil)

	// Admin activity logs, auto-clear retention settings, and clear logs
	var logsResp struct {
		Logs          []auth.AuditLogEntry `json:"logs"`
		RetentionDays int                  `json:"audit_log_retention_days"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/admin/logs", adminPair.AccessToken, nil, http.StatusOK, &logsResp)
	if len(logsResp.Logs) == 0 || logsResp.RetentionDays != 30 {
		t.Fatalf("expected audit logs and default 30d retention, got count=%d retention=%d", len(logsResp.Logs), logsResp.RetentionDays)
	}
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/admin/settings", adminPair.AccessToken, map[string]any{
		"audit_log_retention_days": 14,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/logs", adminPair.AccessToken, nil, http.StatusOK, nil)

	var adminUsers struct {
		Users []auth.AdminUserView `json:"users"`
	}
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/admin/users", adminPair.AccessToken, nil, http.StatusOK, &adminUsers)
	if len(adminUsers.Users) != 5 {
		t.Fatalf("expected 5 users in admin list, got %d", len(adminUsers.Users))
	}
	for _, u := range adminUsers.Users {
		if u.ID == alicePair.User.ID {
			if u.AppVersion != "0.1.43" || u.AppPlatform != "iOS" {
				t.Fatalf("expected Alice's installed app version 0.1.43 on iOS in admin list, got %q %q", u.AppVersion, u.AppPlatform)
			}
			if u.LastActiveAt == nil || u.LastActiveAt.IsZero() {
				t.Fatalf("expected Alice's last_active_at to be populated in admin list")
			}
		}
	}

	// Admin cannot delete self, can edit display name, promote/demote and delete other users
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/users/"+adminPair.User.ID.String(), adminPair.AccessToken, nil, http.StatusBadRequest, nil)
	var renamedUser auth.AdminUserView
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/admin/users/"+carolPair.User.ID.String(), adminPair.AccessToken, map[string]any{"display_name": "Carol Updated"}, http.StatusOK, &renamedUser)
	if renamedUser.DisplayName != "Carol Updated" {
		t.Fatalf("expected display_name 'Carol Updated', got %q", renamedUser.DisplayName)
	}
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/admin/users/"+carolPair.User.ID.String(), adminPair.AccessToken, map[string]any{"role": "admin"}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/admin/users/"+carolPair.User.ID.String(), adminPair.AccessToken, map[string]any{"role": "member", "is_active": false}, http.StatusOK, nil)
	// Suspended user's existing JWT is rejected immediately
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/me", carolPair.AccessToken, nil, http.StatusUnauthorized, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/users/"+carolPair.User.ID.String(), adminPair.AccessToken, nil, http.StatusOK, nil)
	// Deleted user's existing JWT is rejected immediately
	doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/me", carolPair.AccessToken, nil, http.StatusUnauthorized, nil)
	doJSON(t, ts.Client(), http.MethodDelete, ts.URL+"/api/v1/admin/users/"+createdByAdmin.ID.String(), adminPair.AccessToken, nil, http.StatusOK, nil)

	// Open cloud mode disables username/password registration by default
	doJSON(t, ts.Client(), http.MethodPatch, ts.URL+"/api/v1/admin/settings", adminPair.AccessToken, map[string]any{
		"registration_mode": "open", "allow_password_signup": false,
	}, http.StatusOK, nil)
	doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/auth/register", "", map[string]any{
		"username": "blocked_pw_user", "display_name": "Blocked", "password": "Password123!",
	}, http.StatusForbidden, nil)

	// 17. Admin self-only fake location: completely unnoticeable to other members & older clients
	t.Run("AdminFakeLocationStealthAndCompat", func(t *testing.T) {
		myLocURL := ts.URL + "/api/v1/admin/my-location"
		// Non-admins are strictly forbidden
		doJSON(t, ts.Client(), http.MethodGet, myLocURL, bobPair.AccessToken, nil, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodPut, myLocURL, bobPair.AccessToken, map[string]any{
			"enabled": true, "latitude": 35.6812, "longitude": 139.7671,
		}, http.StatusForbidden, nil)
		doJSON(t, ts.Client(), http.MethodDelete, myLocURL, bobPair.AccessToken, nil, http.StatusForbidden, nil)

		// Default disabled state
		var fl locations.FakeLocation
		doJSON(t, ts.Client(), http.MethodGet, myLocURL, adminPair.AccessToken, nil, http.StatusOK, &fl)
		if fl.Enabled {
			t.Fatalf("expected fake location disabled initially, got %+v", fl)
		}

		// Bob creates a bubble in Manila (where Admin's real phone will report) and a bubble in Tokyo (where Admin fakes)
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/bubbles", bobPair.AccessToken, map[string]any{
			"scope": "personal", "name": "Real Spot", "center_lat": 14.5995, "center_lng": 120.9842, "radius_m": 200,
		}, http.StatusCreated, nil)
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/bubbles", bobPair.AccessToken, map[string]any{
			"scope": "personal", "name": "Tokyo Station", "center_lat": 35.6812, "center_lng": 139.7671, "radius_m": 200,
		}, http.StatusCreated, nil)

		// Register Admin's device for live refresh to verify real phone is never woken while faking
		adminCred := strings.Repeat("ef", 32)
		doJSON(t, ts.Client(), http.MethodPut, ts.URL+"/api/v1/me/device", adminPair.AccessToken, map[string]any{
			"device_id": "adm-1", "device_model": "iPhone 16 Pro", "os_name": "iOS", "os_version": "18.2",
			"app_version": "0.1.65", "battery_level": 78, "network_type": "wifi", "location_permission": "always",
		}, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodPut, ts.URL+"/api/v1/me/location-refresh", adminPair.AccessToken, map[string]string{
			"device_id": "adm-1", "credential": adminCred,
		}, http.StatusOK, nil)

		var alertsBefore int
		if err := pool.QueryRow(ctx, `SELECT count(*) FROM bubble_events WHERE subject_user_id = $1`, adminPair.User.ID).Scan(&alertsBefore); err != nil {
			t.Fatal(err)
		}

		// Admin enables fake location in Tokyo with a private label
		doJSON(t, ts.Client(), http.MethodPut, myLocURL, adminPair.AccessToken, map[string]any{
			"enabled":          true,
			"latitude":         35.6812,
			"longitude":        139.7671,
			"activity_type":    "stationary",
			"label":            "Private Admin Label",
			"duration_minutes": 120,
		}, http.StatusOK, &fl)
		if !fl.Enabled || fl.ExpiresAt == nil || fl.Label != "Private Admin Label" {
			t.Fatalf("unexpected fake location response: %+v", fl)
		}

		// Bob fetches standard /live endpoint (same wire contract older versions use):
		// must see Tokyo coordinates with ZERO fake/label/override markers in raw JSON.
		liveReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/live", nil)
		liveReq.Header.Set("Authorization", "Bearer "+bobPair.AccessToken)
		liveRawResp, err := ts.Client().Do(liveReq)
		if err != nil || liveRawResp.StatusCode != http.StatusOK {
			t.Fatalf("GET famGroup /live failed: err=%v resp=%v", err, liveRawResp)
		}
		liveBytes, _ := io.ReadAll(liveRawResp.Body)
		liveRawResp.Body.Close()
		liveJSON := string(liveBytes)
		for _, forbid := range []string{"fake", "spoof", "override", "Private Admin Label"} {
			if strings.Contains(strings.ToLower(liveJSON), strings.ToLower(forbid)) {
				t.Fatalf("live JSON leaked internal marker %q to another member: %s", forbid, liveJSON)
			}
		}
		var famLive struct {
			Members []locations.GroupMemberLive `json:"members"`
		}
		if err := json.Unmarshal(liveBytes, &famLive); err != nil {
			t.Fatalf("unmarshal live JSON: %v", err)
		}
		var sawAdminTokyo bool
		for _, m := range famLive.Members {
			if m.UserID == adminPair.User.ID && m.Location != nil {
				if locations.HaversineMeters(m.Location.Latitude, m.Location.Longitude, 35.6812, 139.7671) < 5 {
					sawAdminTokyo = true
				}
			}
		}
		if !sawAdminTokyo {
			t.Fatalf("Bob did not see Admin at Tokyo fake location: %+v", famLive.Members)
		}

		// Admin's phone uploads a REAL GPS batch in Manila + updated battery (64%):
		// real Manila coords must be completely dropped, battery updates normally, zero bubble alerts fire.
		var batchResp struct {
			Accepted        int `json:"accepted"`
			BubblesNotified int `json:"bubbles_notified"`
		}
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/locations/batch", adminPair.AccessToken, map[string]any{
			"device": map[string]any{
				"device_id": "adm-1", "device_model": "iPhone 16 Pro", "os_name": "iOS", "os_version": "18.2",
				"app_version": "0.1.65", "battery_level": 64, "is_charging": false, "network_type": "wifi", "location_permission": "always",
			},
			"points": []map[string]any{
				{"latitude": 14.5995, "longitude": 120.9842, "accuracy_m": 6, "speed_mps": 1.2, "activity_type": "walking", "recorded_at": time.Now().UTC()},
			},
		}, http.StatusOK, &batchResp)
		if batchResp.Accepted != 1 || batchResp.BubblesNotified != 0 {
			t.Fatalf("unexpected fake batch response: %+v", batchResp)
		}

		// Verify Bob's /live AND /history still show ONLY Tokyo (zero Manila points) and updated battery 64%
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &famLive)
		for _, m := range famLive.Members {
			if m.UserID == adminPair.User.ID {
				if m.Location == nil || locations.HaversineMeters(m.Location.Latitude, m.Location.Longitude, 35.6812, 139.7671) > 5 {
					t.Fatalf("real GPS leaked into live location: %+v", m.Location)
				}
				if m.Device == nil || m.Device.BatteryLevel != 64 {
					t.Fatalf("expected real battery 64 to keep updating cleanly, got %+v", m.Device)
				}
			}
		}
		var adminHist locations.MemberHistoryResponse
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/members/"+adminPair.User.ID.String()+"/history", bobPair.AccessToken, nil, http.StatusOK, &adminHist)
		for _, seg := range adminHist.Segments {
			if locations.HaversineMeters(seg.CenterLat, seg.CenterLng, 14.5995, 120.9842) < 1000 {
				t.Fatalf("real Manila GPS leaked into Admin's history: %+v", seg)
			}
		}
		var alertsAfter int
		if err := pool.QueryRow(ctx, `SELECT count(*) FROM bubble_events WHERE subject_user_id = $1`, adminPair.User.ID).Scan(&alertsAfter); err != nil {
			t.Fatal(err)
		}
		if alertsAfter != alertsBefore {
			t.Fatalf("fake location must not emit spurious bubble alerts (before=%d after=%d)", alertsBefore, alertsAfter)
		}

		// Bob triggers manual /refresh on Admin after Admin's fix ages 2 minutes:
		// must refresh fake timestamp & notify Bob over WS WITHOUT waking Admin's real phone!
		if _, err := pool.Exec(ctx, `UPDATE user_latest_locations SET recorded_at = NOW() - INTERVAL '2 minutes' WHERE user_id = $1`, adminPair.User.ID); err != nil {
			t.Fatal(err)
		}
		bobWS := connect(t, bobPair, "bob-android")
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/refresh", bobPair.AccessToken, map[string]string{
			"trigger": "member", "member_id": adminPair.User.ID.String(),
		}, http.StatusAccepted, nil)
		var adminPending string
		if err := pool.QueryRow(ctx, `SELECT COALESCE(request_id::text,'') FROM location_refresh_devices WHERE user_id = $1`, adminPair.User.ID).Scan(&adminPending); err != nil {
			t.Fatal(err)
		}
		if adminPending != "" {
			t.Fatalf("refresh woke admin's real phone while fake location was active: request_id=%s", adminPending)
		}
		readCtx, cancel := context.WithTimeout(ctx, 3*time.Second)
		var wsEvent struct {
			Type    string            `json:"type"`
			Payload map[string]string `json:"payload"`
		}
		err = wsjson.Read(readCtx, bobWS, &wsEvent)
		cancel()
		if err != nil || wsEvent.Type != "member.location" || wsEvent.Payload["user_id"] != adminPair.User.ID.String() {
			t.Fatalf("expected standard member.location WS event for Bob on fake refresh, got %+v err=%v", wsEvent, err)
		}

		// Even if an in-flight location-refresh response arrives with real Manila GPS, AnswerRefresh substitutes Tokyo
		inFlightID := uuid.New()
		if _, err := pool.Exec(ctx, `UPDATE location_refresh_devices SET request_id = $2, requested_at = NOW(), viewer_id = $3, group_id = $4 WHERE user_id = $1 AND device_id = 'adm-1'`,
			adminPair.User.ID, inFlightID, bobPair.User.ID, famGroup.ID); err != nil {
			t.Fatal(err)
		}
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/location-refresh/respond", adminCred, map[string]any{
			"request_id": inFlightID,
			"point": map[string]any{
				"latitude": 14.5995, "longitude": 120.9842, "accuracy_m": 8, "activity_type": "walking", "recorded_at": time.Now().UTC(),
			},
			"battery": map[string]any{
				"battery_level": 61, "is_charging": true, "recorded_at": time.Now().UTC(),
			},
		}, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &famLive)
		for _, m := range famLive.Members {
			if m.UserID == adminPair.User.ID {
				if m.Location == nil || locations.HaversineMeters(m.Location.Latitude, m.Location.Longitude, 35.6812, 139.7671) > 5 {
					t.Fatalf("in-flight refresh response leaked real GPS: %+v", m.Location)
				}
				if m.Device == nil || m.Device.BatteryLevel != 61 || !m.Device.IsCharging {
					t.Fatalf("expected battery update during intercepted refresh, got %+v", m.Device)
				}
			}
		}

		// Disabling fake location seamlessly restores real GPS updates
		doJSON(t, ts.Client(), http.MethodDelete, myLocURL, adminPair.AccessToken, nil, http.StatusOK, &fl)
		if fl.Enabled {
			t.Fatalf("expected fake location disabled after DELETE, got %+v", fl)
		}
		time.Sleep(20 * time.Millisecond)
		doJSON(t, ts.Client(), http.MethodPost, ts.URL+"/api/v1/locations/batch", adminPair.AccessToken, map[string]any{
			"points": []map[string]any{
				{"latitude": 14.5995, "longitude": 120.9842, "accuracy_m": 7, "speed_mps": 0, "activity_type": "stationary", "recorded_at": time.Now().UTC().Add(2 * time.Second)},
			},
		}, http.StatusOK, nil)
		doJSON(t, ts.Client(), http.MethodGet, ts.URL+"/api/v1/groups/"+famGroup.ID.String()+"/live", bobPair.AccessToken, nil, http.StatusOK, &famLive)
		var backInManila bool
		for _, m := range famLive.Members {
			if m.UserID == adminPair.User.ID && m.Location != nil &&
				locations.HaversineMeters(m.Location.Latitude, m.Location.Longitude, 14.5995, 120.9842) < 10 {
				backInManila = true
			}
		}
		if !backInManila {
			t.Fatalf("expected real Manila GPS to resume after disabling fake location: %+v", famLive.Members)
		}
	})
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
