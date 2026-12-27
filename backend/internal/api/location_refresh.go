package api

import (
	"context"
	"encoding/hex"
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

func refreshError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, locations.ErrForbidden):
		writeErr(w, http.StatusForbidden, "location request unavailable")
	case errors.Is(err, locations.ErrInvalid):
		writeErr(w, http.StatusBadRequest, "invalid location request")
	default:
		slog.Error("location refresh failed", "error", err)
		writeErr(w, http.StatusInternalServerError, "could not process location request")
	}
}

func (s *Server) handleLocationRefreshRegistration(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		DeviceID   string `json:"device_id"`
		Credential string `json:"credential"`
		Token      string `json:"location_token"`
	}
	if err := decodeJSON(r, &body); err != nil || strings.TrimSpace(body.DeviceID) == "" || len(body.DeviceID) > 128 {
		refreshError(w, locations.ErrInvalid)
		return
	}
	var hash string
	if r.Method == http.MethodPut {
		credential, err := hex.DecodeString(body.Credential)
		_, tokenErr := hex.DecodeString(body.Token)
		if err != nil || len(credential) != 32 || tokenErr != nil || len(body.Token) > 4096 {
			refreshError(w, locations.ErrInvalid)
			return
		}
		hash = auth.HashOpaqueToken(body.Credential)
	}
	if err := s.locations.SetRefreshDevice(r.Context(), claims.UserID, body.DeviceID, hash, body.Token); err != nil {
		refreshError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"enabled": hash != ""})
}

func (s *Server) handleRequestLocationRefresh(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	group, err := uuid.Parse(chi.URLParam(r, "groupId"))
	var body struct {
		Trigger string     `json:"trigger"`
		Member  *uuid.UUID `json:"member_id"`
	}
	if err != nil || decodeJSON(r, &body) != nil || (body.Trigger == "member") != (body.Member != nil) {
		refreshError(w, locations.ErrInvalid)
		return
	}
	var minAge time.Duration
	manual := false
	switch body.Trigger {
	case "map":
		minAge = 2 * time.Minute
	case "member", "manual":
		minAge = 30 * time.Second
		manual = true
	default:
		refreshError(w, locations.ErrInvalid)
		return
	}
	targets, err := s.locations.RequestRefresh(r.Context(), claims.UserID, group, body.Member, minAge, manual)
	if err != nil {
		refreshError(w, err)
		return
	}
	for _, target := range targets {
		go s.sendLocationRequest(target)
	}
	if fakeUsers, histWrote, fErr := s.locations.RefreshFakeGroupSubjects(r.Context(), claims.UserID, group, body.Member, minAge); fErr == nil {
		for _, subject := range fakeUsers {
			if histWrote {
				s.bumpHistoryCacheVersion(r.Context(), subject)
			}
			viewers, vErr := s.privacy.EligibleViewersForSubject(r.Context(), subject)
			if vErr == nil && len(viewers) > 0 {
				ids := make([]uuid.UUID, 0, len(viewers))
				for id := range viewers {
					ids = append(ids, id)
				}
				s.hub.Publish(r.Context(), ids, "member.location", map[string]uuid.UUID{"user_id": subject})
			}
		}
	}
	writeJSON(w, http.StatusAccepted, map[string]string{"status": "accepted"})
}

func (s *Server) sendLocationRequest(target locations.RefreshTarget) {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if target.Token != "" && s.notifier.APNsEnabled() {
		err := s.notifier.RequestLocation(ctx, target.Token, target.RequestID)
		if err == nil {
			s.hub.RequestLocation(ctx, target.UserID, target.DeviceID, target.RequestID)
			return
		}
		slog.Warn("location push failed", "error", err)
		if !errors.Is(err, notify.ErrLocationPushRejected) {
			// Still publish over live WebSocket if connected.
			s.hub.RequestLocation(ctx, target.UserID, target.DeviceID, target.RequestID)
			return
		}
		if errors.Is(err, notify.ErrInvalidLocationToken) {
			if err := s.locations.InvalidateLocationToken(ctx, target); err != nil {
				slog.Error("could not clear rejected location token", "error", err)
			}
		}
	}
	// Fallback when no dedicated Location Push extension token is present: wake suspended
	// apps via silent background push while also publishing over any live WebSocket.
	if target.PushToken != "" {
		switch target.Platform {
		case "ios":
			if s.notifier.APNsEnabled() {
				if err := s.notifier.RequestLocationBackground(ctx, target.PushToken, target.RequestID); err != nil {
					slog.Warn("silent APNs location refresh push failed", "error", err)
					if errors.Is(err, notify.ErrInvalidPushToken) {
						if clearErr := s.locations.InvalidatePushToken(ctx, target); clearErr != nil {
							slog.Error("could not clear invalid push token", "error", clearErr)
						}
					}
				}
			}
		case "android":
			if s.notifier.FCMEnabled() {
				if err := s.notifier.SendSilentFCM(ctx, target.PushToken, map[string]string{
					"type":       "location.request",
					"request_id": target.RequestID.String(),
				}); err != nil {
					slog.Warn("silent FCM location refresh push failed", "error", err)
				}
			}
		}
	}
	s.hub.RequestLocation(ctx, target.UserID, target.DeviceID, target.RequestID)
}

func (s *Server) handleLocationRefreshResponse(w http.ResponseWriter, r *http.Request) {
	credential, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok || len(credential) != 64 {
		writeErr(w, http.StatusUnauthorized, "installation credential required")
		return
	}
	var body struct {
		RequestID uuid.UUID                `json:"request_id"`
		Battery   *locations.BatterySample `json:"battery"`
		Point     *struct {
			locations.PointInput
			Latitude  *float64 `json:"latitude"`
			Longitude *float64 `json:"longitude"`
		} `json:"point"`
	}
	if err := decodeJSON(r, &body); err != nil || body.RequestID == uuid.Nil {
		refreshError(w, locations.ErrInvalid)
		return
	}
	report := locations.RefreshReport{RequestID: body.RequestID, Battery: body.Battery}
	if point := body.Point; point != nil {
		// Missing coordinates must not decode as a valid fix on the equator or prime meridian.
		if point.Latitude == nil || point.Longitude == nil {
			refreshError(w, locations.ErrInvalid)
			return
		}
		report.Point = &point.PointInput
		report.Point.Latitude, report.Point.Longitude = *point.Latitude, *point.Longitude
	}
	check := strings.HasSuffix(r.URL.Path, "/check")
	subject, event, err := s.locations.AnswerRefresh(r.Context(), auth.HashOpaqueToken(credential), report, check)
	if err != nil {
		refreshError(w, err)
		return
	}
	if event != "" {
		viewers, err := s.privacy.EligibleViewersForSubject(r.Context(), subject)
		if err != nil {
			slog.Error("could not notify live location viewers", "error", err)
		} else {
			ids := make([]uuid.UUID, 0, len(viewers))
			for id := range viewers {
				ids = append(ids, id)
			}
			s.hub.Publish(r.Context(), ids, event, map[string]uuid.UUID{"user_id": subject})
		}
	}
	writeJSON(w, http.StatusOK, map[string]bool{"updated": event != ""})
}
