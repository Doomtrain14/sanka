package realtime

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"sync"
	"sync/atomic"
	"time"

	"github.com/coder/websocket"
	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
)

const redisChannel = "sanka:ws:events"

type EventEnvelope struct {
	Type      string    `json:"type"`
	Timestamp time.Time `json:"timestamp"`
	Payload   any       `json:"payload"`
}

type busPacket struct {
	TargetUserIDs []uuid.UUID     `json:"target_user_ids"`
	DeviceID      string          `json:"device_id,omitempty"`
	Type          string          `json:"type,omitempty"`
	Event         json.RawMessage `json:"event"`
}

type clientConn struct {
	userID   uuid.UUID
	deviceID string
	send     chan []byte
	cancel   context.CancelFunc
	// background is set while the app isn't on screen (it says so with a presence message).
	background atomic.Bool
}

// Live map traffic only matters while the map can be seen. Apps in the background are spared it,
// so a phone isn't woken every time someone in its groups moves; chats, alerts and invites still
// arrive, and the app refreshes the map when it comes back.
var foregroundOnlyEvents = map[string]bool{
	"member.location": true,
	"member.device":   true,
	"member.profile":  true,
}

func (c *clientConn) wants(eventType string) bool {
	return !(c.background.Load() && foregroundOnlyEvents[eventType])
}

// clientMessage is what apps send over the socket: {"type":"presence","payload":{"state":"background"}}.
type clientMessage struct {
	Type    string `json:"type"`
	Payload struct {
		State string `json:"state"`
	} `json:"payload"`
}

func (c *clientConn) handleMessage(data []byte) {
	var msg clientMessage
	if err := json.Unmarshal(data, &msg); err != nil {
		return
	}
	if msg.Type == "presence" {
		c.background.Store(msg.Payload.State == "background")
	}
}

type Hub struct {
	mu      sync.RWMutex
	clients map[uuid.UUID]map[*clientConn]struct{}
	rdb     *redis.Client
}

func NewHub(rdb *redis.Client) *Hub {
	return &Hub{
		clients: make(map[uuid.UUID]map[*clientConn]struct{}),
		rdb:     rdb,
	}
}

func (h *Hub) OnlineUserCount() int {
	if h == nil {
		return 0
	}
	h.mu.RLock()
	defer h.mu.RUnlock()
	return len(h.clients)
}

func (h *Hub) StartRedisSubscriber(ctx context.Context) {
	if h.rdb == nil {
		return
	}
	go func() {
		pubsub := h.rdb.Subscribe(ctx, redisChannel)
		defer pubsub.Close()
		ch := pubsub.Channel()
		for {
			select {
			case <-ctx.Done():
				return
			case msg, ok := <-ch:
				if !ok {
					return
				}
				var pkt busPacket
				if err := json.Unmarshal([]byte(msg.Payload), &pkt); err != nil {
					continue
				}
				h.deliverLocal(pkt.TargetUserIDs, pkt.DeviceID, pkt.Type, pkt.Event)
			}
		}
	}()
}

// Publish sends an event exclusively to the specified authorized user IDs.
func (h *Hub) Publish(ctx context.Context, targetUserIDs []uuid.UUID, eventType string, payload any) {
	h.publish(ctx, targetUserIDs, "", eventType, payload)
}

func (h *Hub) RequestLocation(ctx context.Context, userID uuid.UUID, deviceID string, requestID uuid.UUID) {
	if deviceID == "" {
		slog.Error("missing installation for location request")
		return
	}
	h.publish(ctx, []uuid.UUID{userID}, deviceID, "location.request", map[string]uuid.UUID{"request_id": requestID})
}

func (h *Hub) publish(ctx context.Context, targetUserIDs []uuid.UUID, deviceID, eventType string, payload any) {
	if len(targetUserIDs) == 0 {
		return
	}
	env := EventEnvelope{
		Type:      eventType,
		Timestamp: time.Now().UTC(),
		Payload:   payload,
	}
	encoded, err := json.Marshal(env)
	if err != nil {
		return
	}

	if h.rdb != nil {
		pktBytes, err := json.Marshal(busPacket{
			TargetUserIDs: targetUserIDs,
			DeviceID:      deviceID,
			Type:          eventType,
			Event:         encoded,
		})
		if err == nil {
			if err := h.rdb.Publish(ctx, redisChannel, pktBytes).Err(); err == nil {
				return
			}
		}
	}
	h.deliverLocal(targetUserIDs, deviceID, eventType, encoded)
}

func (h *Hub) deliverLocal(userIDs []uuid.UUID, deviceID, eventType string, data []byte) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	for _, uid := range userIDs {
		conns, ok := h.clients[uid]
		if !ok {
			continue
		}
		for c := range conns {
			if (deviceID != "" && c.deviceID != deviceID) || !c.wants(eventType) {
				continue
			}
			select {
			case c.send <- data:
			default:
				// Slow consumer: drop oldest frame rather than blocking hub
			}
			if eventType == "session.revoked" && c.cancel != nil {
				cancel := c.cancel
				time.AfterFunc(150*time.Millisecond, cancel)
			}
		}
	}
}

// RevokeUser pushes a real-time session.revoked event to every active connection for userID
// (across Redis nodes when enabled) and disconnects them shortly after so the app logs out immediately.
func (h *Hub) RevokeUser(ctx context.Context, userID uuid.UUID, reason string) {
	if h == nil {
		return
	}
	h.Publish(ctx, []uuid.UUID{userID}, "session.revoked", map[string]string{"reason": reason})
}

func (h *Hub) HandleWebSocket(w http.ResponseWriter, r *http.Request, userID uuid.UUID) {
	conn, err := websocket.Accept(w, r, &websocket.AcceptOptions{
		InsecureSkipVerify: true,
	})
	if err != nil {
		slog.Debug("websocket accept failed", "error", err)
		return
	}
	defer conn.Close(websocket.StatusNormalClosure, "")

	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()

	client := &clientConn{
		userID:   userID,
		deviceID: r.Header.Get("X-Sanka-Device-ID"),
		send:     make(chan []byte, 64),
		cancel:   cancel,
	}
	h.register(client)
	defer h.unregister(client)

	// Writer goroutine with periodic heartbeat ping. Foreground sockets ping every 30 s for fast
	// dead-connection detection; background sockets ping every 3 min so cellular radios stay idle.
	go func() {
		const (
			fgPingInterval = 30 * time.Second
			bgPingInterval = 3 * time.Minute
		)
		ticker := time.NewTicker(fgPingInterval)
		defer ticker.Stop()
		lastPing := time.Now()
		for {
			select {
			case <-ctx.Done():
				return
			case msg, ok := <-client.send:
				if !ok {
					return
				}
				writeCtx, wCancel := context.WithTimeout(ctx, 10*time.Second)
				err := conn.Write(writeCtx, websocket.MessageText, msg)
				wCancel()
				if err != nil {
					cancel()
					return
				}
			case <-ticker.C:
				want := fgPingInterval
				if client.background.Load() {
					want = bgPingInterval
				}
				if time.Since(lastPing) < want {
					continue
				}
				lastPing = time.Now()
				pingCtx, pCancel := context.WithTimeout(ctx, 5*time.Second)
				err := conn.Ping(pingCtx)
				pCancel()
				if err != nil {
					cancel()
					return
				}
			}
		}
	}()

	// Reader loop: keeps the connection alive and applies presence updates from the app.
	for {
		_, data, err := conn.Read(ctx)
		if err != nil {
			return
		}
		client.handleMessage(data)
	}
}

// DisconnectUser closes all active local WebSocket sessions for a user (used on account deletion).
func (h *Hub) DisconnectUser(userID uuid.UUID) {
	h.mu.RLock()
	conns := make([]*clientConn, 0, len(h.clients[userID]))
	for c := range h.clients[userID] {
		conns = append(conns, c)
	}
	h.mu.RUnlock()
	for _, c := range conns {
		if c.cancel != nil {
			c.cancel()
		}
	}
}

func (h *Hub) register(c *clientConn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.clients[c.userID] == nil {
		h.clients[c.userID] = make(map[*clientConn]struct{})
	}
	h.clients[c.userID][c] = struct{}{}
}

func (h *Hub) unregister(c *clientConn) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if conns, ok := h.clients[c.userID]; ok {
		delete(conns, c)
		if len(conns) == 0 {
			delete(h.clients, c.userID)
		}
	}
	close(c.send)
}
