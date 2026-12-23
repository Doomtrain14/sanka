package notify

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/google/uuid"
)

func TestLocationPushUsesSeparateTopicWithoutAlert(t *testing.T) {
	id := uuid.New()
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "bearer test" {
			t.Error("missing provider authentication")
		}
		if r.URL.Path == "/3/device/alert" {
			if r.Header.Get("apns-topic") != "app.test" || r.Header.Get("apns-push-type") != "alert" ||
				r.Header.Get("apns-expiration") != "" {
				t.Error("ordinary alert used location push headers")
			}
			return
		}
		if r.Method != http.MethodPost || r.URL.Path != "/3/device/abcd" ||
			r.Header.Get("apns-topic") != "app.test.location-query" || r.Header.Get("apns-push-type") != "location" ||
			r.Header.Get("apns-priority") != "10" || r.Header.Get("apns-expiration") != "0" {
			t.Error("incorrect location push request")
		}
		var body map[string]any
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil {
			t.Error(err)
		}
		aps, ok := body["aps"].(map[string]any)
		if !ok || len(aps) != 0 || len(body) != 2 || body["request_id"] != id.String() {
			t.Error("expected only an opaque request ID and an empty aps dictionary")
		}
		w.WriteHeader(http.StatusGone)
	}))
	defer server.Close()
	d := Dispatcher{httpClient: server.Client(), apnsBaseURL: server.URL, apnsBundleID: "app.test",
		apnsJWT: "test", apnsJWTExpires: time.Now().Add(time.Hour)}
	if err := d.RequestLocation(context.Background(), "abcd", id); !errors.Is(err, ErrInvalidLocationToken) {
		t.Fatalf("unregistered token not identified: %v", err)
	}
	if err := d.sendAPNs(context.Background(), "alert", PushMessage{Title: "Ordinary alert"}); err != nil {
		t.Fatal(err)
	}
}

func TestLocationBackgroundPushUsesBackgroundHeaders(t *testing.T) {
	id := uuid.New()
	var gotType, gotPriority, gotTopic, gotExpiry, gotCollapse string
	var gotBody map[string]any
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotType = r.Header.Get("apns-push-type")
		gotPriority = r.Header.Get("apns-priority")
		gotTopic = r.Header.Get("apns-topic")
		gotExpiry = r.Header.Get("apns-expiration")
		gotCollapse = r.Header.Get("apns-collapse-id")
		_ = json.NewDecoder(r.Body).Decode(&gotBody)
		w.WriteHeader(http.StatusOK)
	}))
	defer server.Close()
	d := Dispatcher{httpClient: server.Client(), apnsBaseURL: server.URL, apnsBundleID: "app.test",
		apnsJWT: "test", apnsJWTExpires: time.Now().Add(time.Hour)}
	if err := d.RequestLocationBackground(context.Background(), "devtok", id); err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	aps, _ := gotBody["aps"].(map[string]any)
	if gotType != "background" || gotPriority != "5" || gotTopic != "app.test" || gotExpiry == "" ||
		gotCollapse != "sanka-location-refresh" ||
		aps["content-available"] != float64(1) || gotBody["type"] != "location.request" || gotBody["request_id"] != id.String() {
		t.Fatalf("unexpected silent push: type=%q prio=%q topic=%q exp=%q collapse=%q body=%+v", gotType, gotPriority, gotTopic, gotExpiry, gotCollapse, gotBody)
	}
}
