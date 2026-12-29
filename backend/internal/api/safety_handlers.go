package api

import (
	"context"
	"errors"
	"net/http"
	"strings"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/inbox"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/safety"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

// DispatchSafetyAlerts persists safety notifications to Inbox, publishes real-time WebSocket
// events, and delivers APNs/FCM push notifications.
func (s *Server) DispatchSafetyAlerts(ctx context.Context, alerts []safety.DispatchedAlert) {
	if len(alerts) == 0 {
		return
	}
	for _, al := range alerts {
		actor := al.SubjectID
		if s.inbox != nil {
			if n, err := s.inbox.Create(ctx, inbox.Input{
				UserID:  al.RecipientID,
				Type:    al.Type,
				Title:   al.Title,
				Body:    al.Body,
				Data:    al.Data,
				ActorID: &actor,
			}); err == nil && n != nil && s.hub != nil {
				s.hub.Publish(ctx, []uuid.UUID{al.RecipientID}, "inbox.notification", n)
			}
		}
		if al.Type == inbox.TypeSOSAlert && s.hub != nil {
			s.hub.Publish(ctx, []uuid.UUID{al.RecipientID}, "sos.triggered", map[string]any{
				"title":    al.Title,
				"body":     al.Body,
				"priority": al.Priority,
				"data":     al.Data,
			})
		}
		if s.notifier != nil {
			pushData := make(map[string]string, len(al.Data)+1)
			for k, v := range al.Data {
				pushData[k] = v
			}
			pushData["type"] = al.Type
			s.notifier.SendToUsers(ctx, []uuid.UUID{al.RecipientID}, notify.PushMessage{
				Title: al.Title,
				Body:  al.Body,
				Data:  pushData,
			})
		}
	}
}

func (s *Server) handleGetSafetyAlertPrefs(w http.ResponseWriter, r *http.Request) {
	if s.safety == nil {
		writeJSON(w, http.StatusOK, safety.DefaultAlertPrefs())
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	prefs, err := s.safety.GetPrefs(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load safety alert settings")
		return
	}
	writeJSON(w, http.StatusOK, prefs)
}

func (s *Server) handleUpdateSafetyAlertPrefs(w http.ResponseWriter, r *http.Request) {
	if s.safety == nil {
		writeErr(w, http.StatusNotImplemented, "safety alerts unavailable")
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body safety.AlertPrefs
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid safety alert settings payload")
		return
	}
	if s.billing != nil && s.billing.Enabled() {
		ent, err := s.billing.GetEntitlements(r.Context(), claims.UserID)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription")
			return
		}
		cur, _ := s.safety.GetPrefs(r.Context(), claims.UserID)
		if (body.LowBatteryEnabled && !cur.LowBatteryEnabled && !ent.CanBatteryAlerts) ||
			(body.InactivityEnabled && !cur.InactivityEnabled && !ent.CanBatteryAlerts) {
			writeJSON(w, http.StatusPaymentRequired, map[string]string{
				"error": "Low-Battery and Inactivity alerts require Sanka Plus or Pro",
				"code":  "upgrade_required",
			})
			return
		}
		if body.HighSpeedEnabled && !cur.HighSpeedEnabled && !ent.CanDrivingReports {
			writeJSON(w, http.StatusPaymentRequired, map[string]string{
				"error": "High-Speed Driving alerts require Sanka Pro",
				"code":  "upgrade_required",
			})
			return
		}
	}
	saved, err := s.safety.UpdatePrefs(r.Context(), claims.UserID, body)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to save safety alert settings")
		return
	}
	writeJSON(w, http.StatusOK, saved)
}

func (s *Server) handleTriggerSOS(w http.ResponseWriter, r *http.Request) {
	if s.safety == nil {
		writeErr(w, http.StatusNotImplemented, "SOS unavailable")
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		GroupID   string   `json:"group_id"`
		Latitude  *float64 `json:"latitude"`
		Longitude *float64 `json:"longitude"`
		Message   string   `json:"message"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid SOS payload")
		return
	}
	var gidPtr *uuid.UUID
	if trimmed := strings.TrimSpace(body.GroupID); trimmed != "" {
		gid, err := uuid.Parse(trimmed)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid group_id")
			return
		}
		gidPtr = &gid
	}
	ev, alerts, err := s.safety.TriggerSOS(r.Context(), claims.UserID, gidPtr, body.Latitude, body.Longitude, body.Message)
	if err != nil {
		if errors.Is(err, locations.ErrForbidden) {
			writeErr(w, http.StatusForbidden, "not a member of this group")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to send SOS alert")
		return
	}
	s.DispatchSafetyAlerts(r.Context(), alerts)
	writeJSON(w, http.StatusCreated, ev)
}

func (s *Server) handleMemberDrivingSummary(w http.ResponseWriter, r *http.Request) {
	if s.safety == nil {
		writeErr(w, http.StatusNotImplemented, "driving summary unavailable")
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	subjectID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	summary, err := s.safety.GetDrivingSummary(r.Context(), claims.UserID, gid, subjectID)
	if err != nil {
		switch {
		case errors.Is(err, billing.ErrUpgradeRequired):
			writeJSON(w, http.StatusPaymentRequired, map[string]string{
				"error": err.Error(),
				"code":  "upgrade_required",
			})
		case errors.Is(err, locations.ErrForbidden):
			writeErr(w, http.StatusForbidden, "location history is private or sharing is paused")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to load driving report")
		}
		return
	}
	writeCachedJSON(w, r, summary)
}
