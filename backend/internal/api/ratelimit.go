package api

import (
	"fmt"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/redis/go-redis/v9"
)

type rateLimiter struct {
	rdb    *redis.Client
	mu     sync.Mutex
	local  map[string]*localWindow
	window time.Duration
	limit  int
	prefix string
}

type localWindow struct {
	count   int
	resetAt time.Time
}

func newRateLimiter(rdb *redis.Client, prefix string, limit int, window time.Duration) *rateLimiter {
	return &rateLimiter{
		rdb:    rdb,
		local:  make(map[string]*localWindow),
		window: window,
		limit:  limit,
		prefix: prefix,
	}
}

func (rl *rateLimiter) middleware(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		key := clientIP(r)
		allowed, retryAfter := rl.allow(r, key)
		if !allowed {
			w.Header().Set("Retry-After", fmt.Sprintf("%d", retryAfter))
			writeErr(w, http.StatusTooManyRequests, "too many requests; please try again shortly")
			return
		}
		next.ServeHTTP(w, r)
	})
}

func (rl *rateLimiter) allow(r *http.Request, key string) (bool, int) {
	if rl.rdb != nil {
		bucket := fmt.Sprintf("sanka:rl:%s:%s", rl.prefix, key)
		pipe := rl.rdb.Pipeline()
		incr := pipe.Incr(r.Context(), bucket)
		pipe.Expire(r.Context(), bucket, rl.window)
		if _, err := pipe.Exec(r.Context()); err == nil {
			if incr.Val() > int64(rl.limit) {
				ttl, _ := rl.rdb.TTL(r.Context(), bucket).Result()
				sec := int(ttl.Seconds())
				if sec < 1 {
					sec = 1
				}
				return false, sec
			}
			return true, 0
		}
	}

	now := time.Now()
	rl.mu.Lock()
	defer rl.mu.Unlock()
	if len(rl.local) > 4096 {
		for k, v := range rl.local {
			if now.After(v.resetAt) {
				delete(rl.local, k)
			}
		}
	}
	entry, ok := rl.local[key]
	if !ok || now.After(entry.resetAt) {
		rl.local[key] = &localWindow{count: 1, resetAt: now.Add(rl.window)}
		return true, 0
	}
	entry.count++
	if entry.count > rl.limit {
		sec := int(time.Until(entry.resetAt).Seconds())
		if sec < 1 {
			sec = 1
		}
		return false, sec
	}
	return true, 0
}

func clientIP(r *http.Request) string {
	if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
		first := strings.TrimSpace(strings.Split(xff, ",")[0])
		if first != "" {
			return first
		}
	}
	if xri := strings.TrimSpace(r.Header.Get("X-Real-IP")); xri != "" {
		return xri
	}
	host, _, err := net.SplitHostPort(strings.TrimSpace(r.RemoteAddr))
	if err == nil && host != "" {
		return host
	}
	return r.RemoteAddr
}
