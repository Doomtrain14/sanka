package api

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/groups"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/places"
	"github.com/Doomtrain14/sanka/backend/internal/routing"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

func (s *Server) handleCreateGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	if s.billing != nil {
		if err := s.billing.CanCreateGroup(r.Context(), claims.UserID); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	var body struct {
		Name        string `json:"name"`
		Icon        string `json:"icon"`
		AccentColor string `json:"accent_color"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	g, err := s.groups.Create(r.Context(), claims.UserID, body.Name, body.Icon, body.AccentColor)
	if err != nil {
		if errors.Is(err, groups.ErrInvalidInput) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to create group")
		return
	}
	writeJSON(w, http.StatusCreated, g)
}

func (s *Server) handleListGroups(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	list, err := s.groups.ListForUser(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list groups")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"groups": list})
}

func (s *Server) handleGetGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	detail, err := s.groups.GetForMember(r.Context(), claims.UserID, gid)
	if err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "group not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load group")
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleUpdateGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		Name        *string `json:"name"`
		Icon        *string `json:"icon"`
		AccentColor *string `json:"accent_color"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	detail, err := s.groups.Update(r.Context(), claims.UserID, gid, body.Name, body.Icon, body.AccentColor)
	if err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "group not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "insufficient group permissions")
		case errors.Is(err, groups.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update group")
		}
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleDeleteGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	if err := s.groups.Delete(r.Context(), claims.UserID, gid); err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "group not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "only the group owner can delete this group")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete group")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleInviteGroupMember(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		Username string `json:"username"`
		TTLHours int    `json:"ttl_hours"`
		MaxUses  int    `json:"max_uses"`
	}
	_ = decodeJSON(r, &body)
	inv, err := s.groups.InviteMember(r.Context(), claims.UserID, gid, body.Username, body.TTLHours, body.MaxUses)
	if err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, err.Error())
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "insufficient group permissions")
		case errors.Is(err, groups.ErrAlreadyIn):
			writeErr(w, http.StatusConflict, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create group invite")
		}
		return
	}
	if inv.TargetUserID != uuid.Nil {
		s.notifyGroupInvite(r.Context(), claims.UserID, inv)
	}
	writeJSON(w, http.StatusCreated, inv)
}

func (s *Server) handleListIncomingGroupInvites(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	invites, err := s.groups.ListIncomingInvites(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list invitations")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"invites": invites})
}

func (s *Server) handleRespondGroupInvite(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	invID, err := uuid.Parse(chi.URLParam(r, "inviteId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid invite id")
		return
	}
	var body struct {
		Accept         bool  `json:"accept"`
		SharingEnabled *bool `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	initialSharing := true
	if body.SharingEnabled != nil {
		initialSharing = *body.SharingEnabled
	}
	if body.Accept && s.billing != nil && s.billing.Enabled() {
		var targetPtr *uuid.UUID
		if gid, ok := s.groups.PendingInviteGroupID(r.Context(), claims.UserID, invID); ok {
			targetPtr = &gid
		}
		if err := s.billing.CanJoinGroup(r.Context(), claims.UserID, targetPtr); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	detail, err := s.groups.RespondToInvite(r.Context(), claims.UserID, invID, body.Accept, initialSharing)
	if err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "invitation not found or expired")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to respond to invitation")
		return
	}
	status := "declined"
	if body.Accept {
		status = "accepted"
	}
	_ = s.inbox.ResolveGroupInvite(r.Context(), claims.UserID, invID, status)
	if body.Accept && detail != nil {
		s.notifyMemberJoined(r.Context(), claims.UserID, detail)
	}
	if !body.Accept {
		writeJSON(w, http.StatusOK, map[string]string{"status": "declined"})
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleJoinGroupByCode(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		JoinCode       string `json:"join_code"`
		SharingEnabled *bool  `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	initialSharing := true
	if body.SharingEnabled != nil {
		initialSharing = *body.SharingEnabled
	}
	if s.billing != nil && s.billing.Enabled() {
		var targetPtr *uuid.UUID
		if gid, ok := s.groups.JoinCodeGroupID(r.Context(), body.JoinCode); ok {
			targetPtr = &gid
		}
		if err := s.billing.CanJoinGroup(r.Context(), claims.UserID, targetPtr); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	detail, joined, err := s.groups.JoinByCode(r.Context(), claims.UserID, body.JoinCode, initialSharing)
	if err != nil {
		var codeErr *groups.CodeError
		if errors.As(err, &codeErr) {
			writeErr(w, codeErr.Status, codeErr.Message)
			return
		}
		if errors.Is(err, groups.ErrInvalidCode) {
			writeErr(w, http.StatusForbidden, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to join group")
		return
	}
	if joined {
		s.notifyMemberJoined(r.Context(), claims.UserID, detail)
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleUpdateMyGroupSharing(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		SharingEnabled bool `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	if err := s.groups.UpdateMySharing(r.Context(), claims.UserID, gid, body.SharingEnabled); err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "group membership not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to update group sharing")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"group_id": gid, "sharing_enabled": body.SharingEnabled})
}

func (s *Server) handleRemoveGroupMember(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	var before *groups.GroupDetail
	if targetID != claims.UserID {
		before, _ = s.groups.GetForMember(r.Context(), claims.UserID, gid)
	}
	if err := s.groups.RemoveMember(r.Context(), claims.UserID, gid, targetID); err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "membership not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to remove this member")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to remove member")
		}
		return
	}
	if before != nil {
		s.notifyRemovedFromGroup(r.Context(), claims.UserID, targetID, before)
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "removed"})
}

func (s *Server) handleLocationBatch(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Points []locations.PointInput `json:"points"`
		Device *DeviceStatusInput     `json:"device"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid location batch payload")
		return
	}

	var savedDevice *devices.DeviceStatus
	if body.Device != nil {
		if d, err := s.devices.UpsertDeviceStatus(r.Context(), claims.UserID, body.Device.ToStatus()); err == nil {
			savedDevice = d
			if s.safety != nil {
				if alerts := s.safety.EvaluateBattery(r.Context(), claims.UserID, d.BatteryLevel, d.IsCharging); len(alerts) > 0 {
					s.DispatchSafetyAlerts(r.Context(), alerts)
				}
			}
		}
	}

	// If this admin has an active fake location, drop incoming real GPS coordinates and emit a
	// fresh synthetic check-in at the fake spot instead so real GPS never leaks to other members.
	if fake, fErr := s.locations.ActiveFakeLocation(r.Context(), claims.UserID); fErr == nil && fake != nil {
		latest, histWrote, err := s.locations.RefreshFakeLocation(r.Context(), claims.UserID, fake, true)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to ingest locations")
			return
		}
		if histWrote {
			s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
		}
		if latest != nil {
			s.publishLiveLocation(r.Context(), claims.UserID, latest, savedDevice)
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"accepted":         len(body.Points),
			"bubbles_notified": 0,
		})
		return
	}

	latest, accepted, err := s.locations.IngestBatch(r.Context(), claims.UserID, body.Points)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to ingest locations")
		return
	}
	if accepted > 0 {
		s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	}

	triggeredCount := 0
	if latest != nil {
		s.publishLiveLocation(r.Context(), claims.UserID, latest, savedDevice)
		if s.safety != nil {
			if speedAlerts := s.safety.EvaluateHighSpeed(r.Context(), claims.UserID, body.Points); len(speedAlerts) > 0 {
				s.DispatchSafetyAlerts(r.Context(), speedAlerts)
			}
		}

		alerts, err := s.bubbles.EvaluateLocationUpdate(
			r.Context(), claims.UserID, latest.Latitude, latest.Longitude, latest.AccuracyM, latest.RecordedAt,
		)
		if err == nil && len(alerts) > 0 {
			triggeredCount = len(alerts)
			for _, al := range alerts {
				s.hub.Publish(r.Context(), al.RecipientIDs, "bubble.triggered", al)
				verb := "arrived at"
				if al.EventType == "exit" {
					verb = "left"
				}
				s.recordBubbleAlert(r.Context(), al, verb)
				s.notifier.SendToUsers(r.Context(), al.RecipientIDs, notify.PushMessage{
					Title: fmt.Sprintf("Sanka • %s", al.BubbleName),
					Body:  fmt.Sprintf("%s %s %s", al.SubjectName, verb, al.BubbleName),
					Data: map[string]string{
						"type":            "bubble.triggered",
						"bubble_id":       al.BubbleID.String(),
						"subject_user_id": al.SubjectUserID.String(),
						"event_type":      al.EventType,
					},
				})
			}
		}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"accepted":         accepted,
		"bubbles_notified": triggeredCount,
	})
}

func (s *Server) handleGroupLive(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	members, err := s.locations.GetGroupLive(r.Context(), claims.UserID, gid)
	if err != nil {
		if errors.Is(err, locations.ErrForbidden) {
			writeErr(w, http.StatusForbidden, "not a member of this private group")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load live group locations")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"group_id": gid, "members": members, "supports_location_refresh": true})
}

// handleLookupPlaces names up to 40 points (public map data only: nothing about any member).
func (s *Server) handleLookupPlaces(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Points []struct {
			Lat float64 `json:"lat"`
			Lng float64 `json:"lng"`
		} `json:"points"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	if len(body.Points) > locations.MaxPlaceLookups {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("at most %d points per request", locations.MaxPlaceLookups))
		return
	}
	coords := make([]places.LatLng, 0, len(body.Points))
	for _, p := range body.Points {
		if p.Lat < -90 || p.Lat > 90 || p.Lng < -180 || p.Lng > 180 {
			writeErr(w, http.StatusBadRequest, "invalid coordinates")
			return
		}
		coords = append(coords, places.LatLng{Lat: p.Lat, Lng: p.Lng})
	}
	found, pending := s.locations.LookupPlaces(r.Context(), coords)
	writeJSON(w, http.StatusOK, map[string]any{"places": found, "pending": pending})
}

// handleSearchPlaces forward-geocodes a place name or address (public map data only).
func (s *Server) handleSearchPlaces(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if len([]rune(q)) < 2 || s.places == nil || !s.places.Enabled() {
		writeJSON(w, http.StatusOK, map[string]any{"results": []places.SearchResult{}})
		return
	}
	var biasLat, biasLng float64
	hasBias := false
	if latStr, lngStr := strings.TrimSpace(r.URL.Query().Get("lat")), strings.TrimSpace(r.URL.Query().Get("lng")); latStr != "" && lngStr != "" {
		if la, err1 := strconv.ParseFloat(latStr, 64); err1 == nil && la >= -90 && la <= 90 {
			if ln, err2 := strconv.ParseFloat(lngStr, 64); err2 == nil && ln >= -180 && ln <= 180 {
				biasLat, biasLng, hasBias = la, ln, true
			}
		}
	}
	limit := 6
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil && n >= 1 && n <= 10 {
			limit = n
		}
	}
	results, err := s.places.Search(r.Context(), q, biasLat, biasLng, hasBias, limit)
	if err != nil && len(results) == 0 {
		writeJSON(w, http.StatusOK, map[string]any{"results": []places.SearchResult{}})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"results": results})
}

func (s *Server) handleMemberHistory(w http.ResponseWriter, r *http.Request) {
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

	var from, to time.Time
	if f := r.URL.Query().Get("from"); f != "" {
		parsed, err := time.Parse(time.RFC3339, f)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid from parameter (RFC3339)")
			return
		}
		from = parsed
	}
	if t := r.URL.Query().Get("to"); t != "" {
		parsed, err := time.Parse(time.RFC3339, t)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid to parameter (RFC3339)")
			return
		}
		to = parsed
	}

	var hist *locations.MemberHistoryResponse
	historyDays := 0
	if s.billing != nil && s.billing.Enabled() {
		ent, entErr := s.billing.GetEntitlements(r.Context(), claims.UserID)
		if entErr != nil {
			writeErr(w, http.StatusInternalServerError, "failed to check subscription entitlements")
			return
		}
		if claims.UserID == subjectID {
			historyDays = ent.HistoryDays
		} else {
			historyDays = ent.FriendHistoryDays
		}
	}

	// Serve unchanged 30-day histories from Redis (invalidated immediately when subject ingests new points)
	// and honor HTTP ETag / If-None-Match so mobile clients avoid re-downloading unchanged journeys.
	cacheKey := ""
	if s.rdb != nil && claims.UserID != uuid.Nil {
		ver, _ := s.rdb.Get(r.Context(), "sanka:histver:"+subjectID.String()).Result()
		cacheKey = fmt.Sprintf("sanka:hist:%s:%s:%d:%s", gid.String(), subjectID.String(), historyDays, ver)
		if cachedBytes, cErr := s.rdb.Get(r.Context(), cacheKey).Bytes(); cErr == nil && len(cachedBytes) > 0 {
			// Verify viewer still has privacy access before serving cached payload.
			canView := claims.UserID == subjectID
			if !canView {
				canView, _ = s.privacy.CanViewUserTelemetry(r.Context(), claims.UserID, subjectID, &gid)
			}
			if canView {
				writeCachedRawJSON(w, r, cachedBytes)
				return
			}
		}
	}

	if historyDays > 0 {
		hist, err = s.locations.GetMemberHistoryForDays(r.Context(), claims.UserID, gid, subjectID, from, to, historyDays)
	} else {
		hist, err = s.locations.GetMemberHistory(r.Context(), claims.UserID, gid, subjectID, from, to)
	}
	if err != nil {
		if errors.Is(err, locations.ErrForbidden) {
			writeErr(w, http.StatusForbidden, "location history is private or sharing is paused")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load location history")
		return
	}
	encoded, err := json.Marshal(hist)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to encode location history")
		return
	}
	if cacheKey != "" && s.rdb != nil && !hist.PlacesPending {
		_ = s.rdb.Set(r.Context(), cacheKey, encoded, 30*time.Second).Err()
	}
	writeCachedRawJSON(w, r, encoded)
}

// handleMemberEncounters says how often the caller and a member were together, or nearly.
func (s *Server) handleMemberEncounters(w http.ResponseWriter, r *http.Request) {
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
	var stats *locations.EncounterStats
	if s.billing != nil && s.billing.Enabled() {
		ent, entErr := s.billing.GetEntitlements(r.Context(), claims.UserID)
		if entErr != nil {
			writeErr(w, http.StatusInternalServerError, "failed to check subscription entitlements")
			return
		}
		stats, err = s.locations.GetEncountersForDays(r.Context(), claims.UserID, gid, subjectID, ent.FriendHistoryDays)
	} else {
		stats, err = s.locations.GetEncounters(r.Context(), claims.UserID, gid, subjectID)
	}
	if err != nil {
		switch {
		case errors.Is(err, locations.ErrInvalid):
			writeErr(w, http.StatusBadRequest, "pick someone other than yourself")
		case errors.Is(err, locations.ErrForbidden):
			writeErr(w, http.StatusForbidden, "location history is private or sharing is paused")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to compare histories")
		}
		return
	}
	writeCachedJSON(w, r, stats)
}

// handleRouteETA estimates the drive between two points (?from=lat,lng&to=lat,lng). Only the
// two points reach the router; nothing says whose they are.
func (s *Server) handleRouteETA(w http.ResponseWriter, r *http.Request) {
	parse := func(v string) (float64, float64, bool) {
		parts := strings.Split(v, ",")
		if len(parts) != 2 {
			return 0, 0, false
		}
		lat, err1 := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
		lng, err2 := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
		if err1 != nil || err2 != nil || lat < -90 || lat > 90 || lng < -180 || lng > 180 {
			return 0, 0, false
		}
		return lat, lng, true
	}
	fromLat, fromLng, ok1 := parse(r.URL.Query().Get("from"))
	toLat, toLng, ok2 := parse(r.URL.Query().Get("to"))
	if !ok1 || !ok2 {
		writeErr(w, http.StatusBadRequest, "from and to must be lat,lng")
		return
	}
	eta, err := s.routing.Drive(r.Context(), fromLat, fromLng, toLat, toLng)
	if err != nil {
		switch {
		case errors.Is(err, routing.ErrDisabled):
			writeErr(w, http.StatusNotImplemented, "travel times are turned off on this server")
		case errors.Is(err, routing.ErrNoRoute):
			writeErr(w, http.StatusNotFound, "no route between these points")
		default:
			writeErr(w, http.StatusBadGateway, "the router is unavailable")
		}
		return
	}
	writeJSON(w, http.StatusOK, eta)
}

func (s *Server) handleCreateBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	if s.billing != nil {
		if err := s.billing.CanCreateBubble(r.Context(), claims.UserID); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	var body bubbles.CreateBubbleInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble payload")
		return
	}
	b, err := s.bubbles.Create(r.Context(), claims.UserID, body)
	if err != nil {
		switch {
		case errors.Is(err, bubbles.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to create bubble in this group")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, b.GroupID)
	writeJSON(w, http.StatusCreated, b)
}

func (s *Server) handleListBubbles(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	list, err := s.bubbles.ListForUser(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list bubbles")
		return
	}
	writeCachedJSON(w, r, map[string]any{"bubbles": list})
}

func (s *Server) handleUpdateBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	var body bubbles.UpdateBubbleInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid update payload")
		return
	}
	b, err := s.bubbles.Update(r.Context(), claims.UserID, bid, body)
	if err != nil {
		switch {
		case errors.Is(err, bubbles.ErrNotFound):
			writeErr(w, http.StatusNotFound, "bubble not found")
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to edit this bubble")
		case errors.Is(err, bubbles.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, b.GroupID)
	writeJSON(w, http.StatusOK, b)
}

func (s *Server) handleDeleteBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	if err := s.bubbles.Delete(r.Context(), claims.UserID, bid); err != nil {
		switch {
		case errors.Is(err, bubbles.ErrNotFound):
			writeErr(w, http.StatusNotFound, "bubble not found")
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to delete this bubble")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, nil)
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) notifyBubblesUpdated(r *http.Request, actorID uuid.UUID, groupID *uuid.UUID) {
	if s.hub == nil {
		return
	}
	seen := map[uuid.UUID]struct{}{actorID: {}}
	if groupID != nil && s.groups != nil {
		if detail, err := s.groups.GetForMember(r.Context(), actorID, *groupID); err == nil {
			for _, m := range detail.Members {
				seen[m.UserID] = struct{}{}
			}
		}
	} else if s.privacy != nil {
		if viewers, err := s.privacy.EligibleViewersForSubject(r.Context(), actorID); err == nil {
			for vid := range viewers {
				seen[vid] = struct{}{}
			}
		}
	}
	ids := make([]uuid.UUID, 0, len(seen))
	for id := range seen {
		ids = append(ids, id)
	}
	s.hub.Publish(r.Context(), ids, "bubbles.updated", map[string]any{"actor_id": actorID})
}


func (s *Server) handleUpsertBubbleSubscription(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	var body struct {
		NotifyOnEnter bool `json:"notify_on_enter"`
		NotifyOnExit  bool `json:"notify_on_exit"`
		Muted         bool `json:"muted"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid subscription payload")
		return
	}
	if err := s.bubbles.UpsertSubscription(r.Context(), claims.UserID, bid, body.NotifyOnEnter, body.NotifyOnExit, body.Muted); err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to save bubble preference")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "saved"})
}

func (s *Server) handleListBubbleEvents(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	limit := 50
	if raw := r.URL.Query().Get("limit"); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil {
			limit = n
		}
	}
	events, err := s.bubbles.ListEventsForUser(r.Context(), claims.UserID, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load bubble events")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"events": events})
}

