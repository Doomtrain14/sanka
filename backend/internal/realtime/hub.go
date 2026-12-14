package realtime

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"sync"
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
	Event         json.RawMessage `json:"event"`
}

type clientConn struct {
	userID uuid.UUID
	send   chan []byte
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
				h.deliverLocal(pkt.TargetUserIDs, pkt.Event)
			}
		}
	}()
}

// Publish sends an event exclusively to the specified authorized user IDs.
func (h *Hub) Publish(ctx context.Context, targetUserIDs []uuid.UUID, eventType string, payload any) {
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
			Event:         encoded,
		})
		if err == nil {
			if err := h.rdb.Publish(ctx, redisChannel, pktBytes).Err(); err == nil {
				return
			}
		}
	}
	h.deliverLocal(targetUserIDs, encoded)
}

func (h *Hub) deliverLocal(userIDs []uuid.UUID, data []byte) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	for _, uid := range userIDs {
		conns, ok := h.clients[uid]
		if !ok {
			continue
		}
		for c := range conns {
			select {
			case c.send <- data:
			default:
				// Slow consumer: drop oldest frame rather than blocking hub
			}
		}
	}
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

	client := &clientConn{
		userID: userID,
		send:   make(chan []byte, 64),
	}
	h.register(client)
	defer h.unregister(client)

	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()

	// Writer goroutine with periodic heartbeat ping
	go func() {
		ticker := time.NewTicker(30 * time.Second)
		defer ticker.Stop()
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

	// Reader loop (keeps connection alive and responds to client heartbeats)
	for {
		_, _, err := conn.Read(ctx)
		if err != nil {
			return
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
