package api

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strconv"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/chat"
	"github.com/Doomtrain14/sanka/backend/internal/groups"
	"github.com/Doomtrain14/sanka/backend/internal/inbox"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

// deliverNotification stores a notification, streams it to the user's live
// sessions and optionally sends an OS push when APNs/FCM are configured.
func (s *Server) deliverNotification(ctx context.Context, in inbox.Input, push bool) {
	n, err := s.inbox.Create(ctx, in)
	if err != nil {
		slog.Warn("store notification failed", "type", in.Type, "error", err)
		return
	}
	s.hub.Publish(ctx, []uuid.UUID{in.UserID}, "notification.new", n)
	if !push {
		return
	}
	data := map[string]string{"type": "notification", "notification_type": n.Type, "notification_id": n.ID.String()}
	for k, v := range n.Data {
		if _, taken := data[k]; !taken {
			data[k] = v
		}
	}
	s.notifier.SendToUsers(ctx, []uuid.UUID{in.UserID}, notify.PushMessage{Title: n.Title, Body: n.Body, Data: data})
}

func memberName(detail *groups.GroupDetail, userID uuid.UUID) string {
	for _, m := range detail.Members {
		if m.UserID == userID {
			return m.DisplayName
		}
	}
	return "Someone"
}

func (s *Server) notifyGroupInvite(ctx context.Context, inviterID uuid.UUID, inv *groups.GroupInvite) {
	inviter := inv.InvitedByName
	if inviter == "" {
		inviter = "Someone"
	}
	s.deliverNotification(ctx, inbox.Input{
		UserID: inv.TargetUserID,
		Type:   inbox.TypeGroupInvite,
		Title:  "Group invite",
		Body:   fmt.Sprintf("%s invited you to join %s", inviter, inv.GroupName),
		Data: map[string]string{
			"invite_id":   inv.ID.String(),
			"group_id":    inv.GroupID.String(),
			"group_name":  inv.GroupName,
			"group_icon":  inv.GroupIcon,
			"group_color": inv.GroupColor,
			"status":      "pending",
		},
		ActorID: &inviterID,
	}, true)
}

func (s *Server) notifyMemberJoined(ctx context.Context, joinerID uuid.UUID, detail *groups.GroupDetail) {
	if detail == nil {
		return
	}
	name := memberName(detail, joinerID)
	for _, m := range detail.Members {
		if m.UserID == joinerID {
			continue
		}
		s.deliverNotification(ctx, inbox.Input{
			UserID:  m.UserID,
			Type:    inbox.TypeMemberJoined,
			Title:   detail.Name,
			Body:    fmt.Sprintf("%s joined %s", name, detail.Name),
			Data:    map[string]string{"group_id": detail.ID.String(), "group_name": detail.Name, "group_icon": detail.Icon, "group_color": detail.AccentColor},
			ActorID: &joinerID,
		}, true)
	}
}

func (s *Server) notifyRemovedFromGroup(ctx context.Context, actorID, targetID uuid.UUID, detail *groups.GroupDetail) {
	s.deliverNotification(ctx, inbox.Input{
		UserID:  targetID,
		Type:    inbox.TypeRemovedFromGroup,
		Title:   detail.Name,
		Body:    fmt.Sprintf("%s removed you from %s", memberName(detail, actorID), detail.Name),
		Data:    map[string]string{"group_id": detail.ID.String(), "group_name": detail.Name, "group_icon": detail.Icon, "group_color": detail.AccentColor},
		ActorID: &actorID,
	}, true)
}

// recordBubbleAlert keeps bubble alerts in the inbox. The live
// bubble.triggered event and push are already sent by the caller.
func (s *Server) recordBubbleAlert(ctx context.Context, al bubbles.TriggeredAlert, verb string) {
	data := map[string]string{
		"bubble_id":       al.BubbleID.String(),
		"bubble_name":     al.BubbleName,
		"bubble_icon":     al.BubbleIcon,
		"bubble_color":    al.BubbleColor,
		"bubble_scope":    al.BubbleScope,
		"subject_user_id": al.SubjectUserID.String(),
		"subject_name":    al.SubjectName,
		"event_type":      al.EventType,
		"latitude":        strconv.FormatFloat(al.Latitude, 'f', 6, 64),
		"longitude":       strconv.FormatFloat(al.Longitude, 'f', 6, 64),
		"triggered_at":    al.TriggeredAt.UTC().Format(time.RFC3339),
	}
	subjectID := al.SubjectUserID
	for _, rid := range al.RecipientIDs {
		s.deliverNotification(ctx, inbox.Input{
			UserID:  rid,
			Type:    inbox.TypeBubbleAlert,
			Title:   al.BubbleName,
			Body:    fmt.Sprintf("%s %s %s", al.SubjectName, verb, al.BubbleName),
			Data:    data,
			ActorID: &subjectID,
		}, false)
	}
}

func parseTimeQuery(r *http.Request, key string) (*time.Time, error) {
	raw := r.URL.Query().Get(key)
	if raw == "" {
		return nil, nil
	}
	t, err := time.Parse(time.RFC3339Nano, raw)
	if err != nil {
		return nil, err
	}
	return &t, nil
}

func (s *Server) handleListNotifications(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	before, err := parseTimeQuery(r, "before")
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid before timestamp")
		return
	}
	list, err := s.inbox.List(r.Context(), claims.UserID, limit, before)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list notifications")
		return
	}
	unread, err := s.inbox.UnreadCount(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to count notifications")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"notifications": list, "unread_count": unread})
}

func (s *Server) publishInboxState(ctx context.Context, userID uuid.UUID) int {
	unread, _ := s.inbox.UnreadCount(ctx, userID)
	s.hub.Publish(ctx, []uuid.UUID{userID}, "notification.state", map[string]any{"unread_count": unread})
	return unread
}

func (s *Server) handleMarkNotificationsRead(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		IDs []string `json:"ids"`
	}
	_ = decodeJSON(r, &body)
	ids := make([]uuid.UUID, 0, len(body.IDs))
	for _, raw := range body.IDs {
		id, err := uuid.Parse(raw)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid notification id")
			return
		}
		ids = append(ids, id)
	}
	if err := s.inbox.MarkRead(r.Context(), claims.UserID, ids); err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to update notifications")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"unread_count": s.publishInboxState(r.Context(), claims.UserID)})
}

func (s *Server) handleDeleteNotification(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	id, err := uuid.Parse(chi.URLParam(r, "notificationId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid notification id")
		return
	}
	if err := s.inbox.Delete(r.Context(), claims.UserID, id); err != nil {
		if errors.Is(err, inbox.ErrNotFound) {
			writeErr(w, http.StatusNotFound, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to delete notification")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"unread_count": s.publishInboxState(r.Context(), claims.UserID)})
}

func (s *Server) handleClearNotifications(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	onlyRead := r.URL.Query().Get("scope") == "read"
	deleted, err := s.inbox.Clear(r.Context(), claims.UserID, onlyRead)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to clear notifications")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"deleted": deleted, "unread_count": s.publishInboxState(r.Context(), claims.UserID)})
}

func writeChatErr(w http.ResponseWriter, err error, fallback string) {
	switch {
	case errors.Is(err, chat.ErrNotFound):
		writeErr(w, http.StatusNotFound, err.Error())
	case errors.Is(err, chat.ErrNotConnected):
		writeErr(w, http.StatusForbidden, err.Error())
	case errors.Is(err, chat.ErrSelf), errors.Is(err, chat.ErrEmpty), errors.Is(err, chat.ErrTooLong), errors.Is(err, chat.ErrReaction), errors.Is(err, chat.ErrLocation):
		writeErr(w, http.StatusBadRequest, err.Error())
	default:
		writeErr(w, http.StatusInternalServerError, fallback)
	}
}

func threadIDParam(w http.ResponseWriter, r *http.Request) (uuid.UUID, bool) {
	id, err := uuid.Parse(chi.URLParam(r, "threadId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid chat id")
		return uuid.Nil, false
	}
	return id, true
}

func (s *Server) handleListChats(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	threads, err := s.chat.ListThreads(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list chats")
		return
	}
	total := 0
	for _, t := range threads {
		total += t.UnreadCount
	}
	writeJSON(w, http.StatusOK, map[string]any{"threads": threads, "unread_total": total})
}

func (s *Server) handleListChatContacts(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	contacts, err := s.chat.Contacts(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list contacts")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"contacts": contacts})
}

func (s *Server) handleOpenChat(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		UserID  *uuid.UUID `json:"user_id"`
		GroupID *uuid.UUID `json:"group_id"`
	}
	if err := decodeJSON(r, &body); err != nil || (body.UserID == nil) == (body.GroupID == nil) {
		writeErr(w, http.StatusBadRequest, "provide either a user id or a group id")
		return
	}
	var t *chat.Thread
	var err error
	if body.GroupID != nil {
		t, err = s.chat.OpenGroup(r.Context(), claims.UserID, *body.GroupID)
	} else {
		t, err = s.chat.OpenThread(r.Context(), claims.UserID, *body.UserID)
	}
	if err != nil {
		writeChatErr(w, err, "failed to open chat")
		return
	}
	writeJSON(w, http.StatusOK, t)
}

func (s *Server) handleGetChat(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	t, err := s.chat.GetThread(r.Context(), claims.UserID, tid)
	if err != nil {
		writeChatErr(w, err, "failed to load chat")
		return
	}
	writeJSON(w, http.StatusOK, t)
}

// handleClearChat removes a conversation from the caller's inbox only.
func (s *Server) handleClearChat(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	if err := s.chat.ClearThread(r.Context(), claims.UserID, tid); err != nil {
		writeChatErr(w, err, "failed to remove conversation")
		return
	}
	s.hub.Publish(r.Context(), []uuid.UUID{claims.UserID}, "chat.cleared", map[string]any{"thread_id": tid})
	writeJSON(w, http.StatusOK, map[string]string{"status": "removed"})
}

func (s *Server) handleListChatMessages(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	before, err := parseTimeQuery(r, "before")
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid before timestamp")
		return
	}
	after, err := parseTimeQuery(r, "after")
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid after timestamp")
		return
	}
	t, err := s.chat.GetThread(r.Context(), claims.UserID, tid)
	if err != nil {
		writeChatErr(w, err, "failed to load chat")
		return
	}
	msgs, err := s.chat.Messages(r.Context(), claims.UserID, tid, limit, before, after)
	if err != nil {
		writeChatErr(w, err, "failed to load messages")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"messages": msgs, "peer_last_read_at": t.PeerLastReadAt, "can_send": t.CanSend,
	})
}

func (s *Server) handleSendChatMessage(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	var body struct {
		Body      string               `json:"body"`
		ClientID  string               `json:"client_id"`
		ReplyToID *uuid.UUID           `json:"reply_to_id"`
		Location  *chat.SharedLocation `json:"location"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	sender, err := s.chat.SenderProfile(r.Context(), claims.UserID)
	if err != nil {
		writeChatErr(w, err, "failed to load sender")
		return
	}
	msg, thread, created, err := s.chat.Send(r.Context(), claims.UserID, tid, chat.SendInput{
		Body:      body.Body,
		ClientID:  body.ClientID,
		ReplyToID: body.ReplyToID,
		Location:  body.Location,
	})
	if err != nil {
		writeChatErr(w, err, "failed to send message")
		return
	}
	msg.SenderName = sender.DisplayName
	msg.SenderAvatarColor = sender.AvatarColor
	msg.SenderAvatarURL = sender.AvatarURL
	if !created {
		writeJSON(w, http.StatusOK, msg)
		return
	}
	s.deliverChatMessage(r.Context(), thread, msg, sender)
	writeJSON(w, http.StatusCreated, msg)
}

func (s *Server) deliverChatMessage(ctx context.Context, thread *chat.Thread, msg *chat.Message, sender chat.Peer) {
	recipients, err := s.chat.Recipients(ctx, sender.UserID, thread.ID, &msg.CreatedAt)
	if err != nil {
		slog.Error("load chat delivery recipients", "error", err)
		return
	}
	title := sender.DisplayName
	publish := func(ids []uuid.UUID, muted bool) {
		if thread.Muted == muted {
			ids = append(ids, sender.UserID)
		}
		event := map[string]any{
			"thread_id": thread.ID, "message": msg, "sender": sender, "muted": muted,
		}
		if thread.GroupID != nil {
			event["group_id"] = *thread.GroupID
			event["group_name"] = thread.Peer.DisplayName
		}
		s.hub.Publish(ctx, ids, "chat.message", event)
	}
	publish(recipients.Alerts, false)
	publish(recipients.Silent, true)
	if thread.GroupID != nil {
		title = thread.Peer.DisplayName + " · " + title
	}
	pushBody := msg.Body
	if pushBody == "" && msg.Location != nil {
		if msg.Location.Label != "" {
			pushBody = "📍 " + msg.Location.Label
		} else {
			pushBody = "📍 Shared a location"
		}
	}
	s.notifier.SendToUsers(ctx, recipients.Alerts, notify.PushMessage{
		Title: title,
		Body:  inbox.Truncate(pushBody, 160),
		Data: map[string]string{
			"type":      "chat.message",
			"thread_id": thread.ID.String(),
			"sender_id": sender.UserID.String(),
		},
	})
}

func (s *Server) handleMuteChat(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	var body struct {
		Muted *bool `json:"muted"`
	}
	if err := decodeJSON(r, &body); err != nil || body.Muted == nil {
		writeErr(w, http.StatusBadRequest, "muted must be true or false")
		return
	}
	if err := s.chat.SetMuted(r.Context(), claims.UserID, tid, *body.Muted); err != nil {
		writeChatErr(w, err, "failed to update chat notifications")
		return
	}
	event := map[string]any{"thread_id": tid, "muted": *body.Muted}
	s.hub.Publish(r.Context(), []uuid.UUID{claims.UserID}, "chat.muted", event)
	writeJSON(w, http.StatusOK, event)
}

func (s *Server) publishChatChange(ctx context.Context, actor, tid uuid.UUID, sentAt time.Time, kind string, event any) {
	recipients, err := s.chat.Recipients(ctx, actor, tid, &sentAt)
	if err != nil {
		slog.Error("load chat change recipients", "type", kind, "error", err)
		return
	}
	s.hub.Publish(ctx, append(recipients.All(), actor), kind, event)
}

func (s *Server) handleChatReaction(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	mid, err := uuid.Parse(chi.URLParam(r, "messageId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid message id")
		return
	}
	var body struct {
		Emoji *string `json:"emoji"`
	}
	if err := decodeJSON(r, &body); err != nil || body.Emoji == nil {
		writeErr(w, http.StatusBadRequest, "provide an emoji or an empty string to remove it")
		return
	}
	reactions, sentAt, err := s.chat.SetReaction(r.Context(), claims.UserID, tid, mid, *body.Emoji)
	if err != nil {
		writeChatErr(w, err, "failed to update reaction")
		return
	}
	event := map[string]any{"thread_id": tid, "message_id": mid, "reactions": reactions}
	s.publishChatChange(r.Context(), claims.UserID, tid, sentAt, "chat.reaction", event)
	writeJSON(w, http.StatusOK, event)
}

func (s *Server) handleDeleteChatMessage(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	mid, err := uuid.Parse(chi.URLParam(r, "messageId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid message id")
		return
	}
	sentAt, err := s.chat.DeleteMessage(r.Context(), claims.UserID, tid, mid)
	if err != nil {
		writeChatErr(w, err, "failed to delete message")
		return
	}
	s.publishChatChange(r.Context(), claims.UserID, tid, sentAt, "chat.deleted", map[string]any{
		"thread_id":  tid,
		"message_id": mid,
	})
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleMarkChatRead(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	peer, readAt, err := s.chat.MarkRead(r.Context(), claims.UserID, tid)
	if err != nil {
		writeChatErr(w, err, "failed to mark chat read")
		return
	}
	targets := []uuid.UUID{claims.UserID}
	if peer != nil {
		targets = append(targets, *peer)
	}
	s.hub.Publish(r.Context(), targets, "chat.read", map[string]any{
		"thread_id": tid,
		"user_id":   claims.UserID,
		"read_at":   readAt,
	})
	writeJSON(w, http.StatusOK, map[string]any{"read_at": readAt})
}

func (s *Server) handleChatTyping(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	tid, ok := threadIDParam(w, r)
	if !ok {
		return
	}
	body := struct {
		Typing *bool `json:"typing"`
	}{}
	_ = decodeJSON(r, &body)
	typing := body.Typing == nil || *body.Typing
	recipients, err := s.chat.TypingRecipients(r.Context(), claims.UserID, tid)
	if err != nil {
		writeChatErr(w, err, "failed to update typing state")
		return
	}
	s.hub.Publish(r.Context(), recipients, "chat.typing", map[string]any{
		"thread_id": tid,
		"user_id":   claims.UserID,
		"typing":    typing,
	})
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}
