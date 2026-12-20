package realtime

import (
	"context"
	"testing"

	"github.com/google/uuid"
)

func TestLocationRequestOnlyReachesSelectedConnectedPhone(t *testing.T) {
	h := NewHub(nil)
	user := uuid.New()
	first := &clientConn{userID: user, deviceID: "phone", send: make(chan []byte, 1)}
	second := &clientConn{userID: user, deviceID: "tablet", send: make(chan []byte, 1)}
	first.background.Store(true)
	h.register(first)
	h.register(second)
	h.RequestLocation(context.Background(), user, "phone", uuid.New())
	if len(first.send) != 1 || len(second.send) != 0 {
		t.Fatalf("unexpected location request recipients: %d, %d", len(first.send), len(second.send))
	}
}

func TestBackgroundAppsSkipLiveMapEvents(t *testing.T) {
	h := NewHub(nil)
	uid := uuid.New()
	onScreen := &clientConn{userID: uid, send: make(chan []byte, 8)}
	inPocket := &clientConn{userID: uid, send: make(chan []byte, 8)}
	h.register(onScreen)
	h.register(inPocket)
	inPocket.handleMessage([]byte(`{"type":"presence","payload":{"state":"background"}}`))

	ctx := context.Background()
	h.Publish(ctx, []uuid.UUID{uid}, "member.location", map[string]any{"n": 1})
	h.Publish(ctx, []uuid.UUID{uid}, "chat.message", map[string]any{"n": 2})

	if got := len(onScreen.send); got != 2 {
		t.Fatalf("app on screen should get both events, got %d", got)
	}
	if got := len(inPocket.send); got != 1 {
		t.Fatalf("app in the background should only get the chat, got %d", got)
	}

	inPocket.handleMessage([]byte(`{"type":"presence","payload":{"state":"foreground"}}`))
	h.Publish(ctx, []uuid.UUID{uid}, "member.device", map[string]any{"n": 3})
	if got := len(inPocket.send); got != 2 {
		t.Fatalf("back on screen the app should get map events again, got %d", got)
	}

	// Anything that isn't a presence message leaves the state alone.
	inPocket.handleMessage([]byte(`not json`))
	inPocket.handleMessage([]byte(`{"type":"typing"}`))
	if inPocket.background.Load() {
		t.Fatal("unrelated messages must not change presence")
	}
}
