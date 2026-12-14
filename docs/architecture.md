# Sanka Architecture & Zero-Trust Privacy Model

## Overview

Sanka is composed of four tightly integrated parts:
1. **Go API & Real-Time Server (`backend/`)**: Single static binary handling REST APIs, real-time WebSockets, embedded web invite signup (`GET /invite/{token}`), PostGIS activity path segmentation, bubble geofence evaluation, and push notification dispatch.
2. **PostgreSQL 16 + PostGIS 3.4**: Stores users, invite tokens, private groups, geospatial location points (`GEOGRAPHY(Point, 4326)`), segmented activity routes, device status snapshots, and bubble geofences.
3. **Redis 7**: Powers WebSocket pub/sub fan-out, geofence transition state caching, live online presence, and rate limiting.
4. **Native Mobile Apps (`ios/` & `android/`)**: Native SwiftUI (iOS/iPadOS) and Kotlin/Jetpack Compose (Android phones & tablets) apps using MapLibre Native + OpenFreeMap/OSM vector tiles, native background location + activity recognition, offline point queueing, and adaptive tablet layouts.

## Zero-Trust Admin Privacy Model

Admin privileges in Sanka are strictly scoped to **identity and server lifecycle**:
- Creating, listing, revoking, and deleting **user creation links** (`user_invites`), including bulk clearing of used, expired, or revoked links.
- Listing accounts (ID, username, display name, role, active state) and disabling/re-enabling accounts.

Admins have **zero special privileges** for location, path history, bubbles, or device telemetry:
- Every telemetry query passes through `internal/privacy.Service.CanViewUserTelemetry(viewerID, subjectID, groupID)`.
- Visibility requires:
  1. `viewerID == subjectID`, **OR**
  2. `subject.is_active == true`, `subject.global_sharing_enabled == true`, `subject.sharing_paused_until` is unset or expired, AND both `viewerID` and `subjectID` are active members of the same private group where `subject` has `sharing_enabled = true`.
- `viewer.role` is never inspected in `internal/privacy`, `internal/locations`, `internal/devices`, `internal/bubbles`, or `internal/realtime`.

## Activity Recognition & Path Segmentation

1. Mobile devices collect GPS points enriched with hardware motion activity (`stationary`, `walking`, `running`, `cycling`, `driving`, `transit`, `unknown`) and confidence levels.
2. Points are queued locally (SQLite/Room) when offline and uploaded in batches (`POST /api/v1/locations/batch`).
3. The backend filters high-noise accuracy spikes (>100m) and unrealistic jumps, stores filtered points in `location_points`, and merges contiguous points into `activity_segments` with total distance, average/max speed, duration, stop detection (stationary >= 3 minutes), and GeoJSON coordinates.
4. A background retention worker purges location points, segments, and bubble events older than `LOCATION_RETENTION_DAYS` (default: `30`). Users can wipe their own history anytime via `DELETE /api/v1/me/history`.

## Bubble Map Spaces (Geofence Engine)

- Supports **personal private bubbles** (visible only to the creator; triggers only for friends actively sharing location with the creator in at least one mutual group) and **group-shared bubbles** (visible to all members of that private group, with per-member notification preferences).
- Anti-flap protection combines:
  - Spatial hysteresis buffer (`max(15m, accuracy_m)` outside the bubble radius required to confirm an exit after entry).
  - Per-bubble configurable cooldown (`cooldown_sec`, default 120s) tracked in `bubble_states`.
- Confirmed transitions write a `bubble_events` record, emit live WebSocket events, and dispatch APNs (iOS) / FCM (Android) push notifications.

## Notification Inbox & Member Chat

- `notifications` stores a per-user inbox (group invites, members joining, removals, bubble alerts) so nothing is lost while a device is offline; each user keeps at most 300 entries. New entries stream live as `notification.new` and are pushed via APNs/FCM when configured.
- Direct chat is only possible between active users who currently share at least one private group (`chat_threads` holds one thread per user pair; `chat_messages` holds the messages; `chat_reads` holds each participant's read watermark for unread counts and "Seen" receipts). Admins get no access to other people's conversations.
- Sends are idempotent through a client-generated `client_id`, so retries after flaky connections never duplicate messages. Live events: `chat.message`, `chat.read`, `chat.typing`, `chat.deleted`, `chat.cleared`.
- Removing a conversation is per user: `chat_reads.cleared_at` hides the thread and every message up to that moment for the person who removed it, while the other participant keeps the full history.
- Apps catch up over REST after every reconnect, de-duplicate alerts by id, and suppress alerts for the conversation currently on screen. Android keeps the realtime connection in the process kept alive by the location service (and polls once a minute if the socket drops); iOS releases the socket in the background and polls the inbox when background location updates wake the app, unless the user turns on *Live Background Updates*, which keeps location and the socket running. While a socket is down in the foreground, both apps poll every few seconds. True background push on iOS needs APNs (a paid Apple Developer account and a `.p8` key configured on the server).

## Location Update Cadence

- **Android**: the foreground location service reports moves (12 m+ in balanced mode) and runs a heartbeat that requests a fresh fix and device status when nothing was uploaded for 2 minutes (1 minute with high precision). Battery-optimization exemption (offered in Settings) keeps it reliable in Doze.
- **iOS**: in the foreground, moves are reported by the distance filter (15 m, or 8 m with high precision) plus a heartbeat every 2 minutes (1 minute high precision). In the background iOS only wakes the app for significant location changes (~500 m) unless *Live Background Updates* is on (continuous updates at 30 m with automatic pausing; requires *Always* location permission).
