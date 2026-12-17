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

1. Mobile devices collect GPS points enriched with hardware motion activity and confidence levels. The apps and the server show four activities: walk, run, drive and stop. Cycling, transit and any other vehicle count as driving, and the server normalizes older `cycling`/`transit` points the same way when it returns history and live locations.
2. Points are queued locally (SQLite/Room) when offline and uploaded in batches (`POST /api/v1/locations/batch`).
3. The backend filters high-noise accuracy spikes (>100m) and unrealistic jumps, stores filtered points in `location_points`, and merges contiguous points into `activity_segments` with total distance, average/max speed, duration, stop detection (stationary >= 3 minutes), and GeoJSON coordinates.
4. Brief flips between activities (GPS speed noise, a red light mid-drive) are absorbed into the surrounding activity, then segments are grouped into a **timeline**: stops of 10+ minutes become *stays* and everything between two stays is one *journey* ("Home → Office") listing its walks, drives and short stops. Small movements around a place fold into that stay, and a journey still underway is marked as ongoing.. Timeline places are named server-side by `internal/places`: Photon (nearest named establishment within ~120 m plus street/area/city), falling back to Nominatim, rate limited per provider and cached in `place_cache` per ~55 m cell. Lookups that don't fit the request's 2.5 s budget finish in the background and the response says `places_pending` so the apps refetch. Stop and route coordinates therefore reach these OpenStreetMap services (from the server, not the phone); set `GEOCODER_ENABLED=false` or point `GEOCODER_PHOTON_URL`/`GEOCODER_NOMINATIM_URL` at self-hosted instances to keep them private. The apps always show a viewer's own bubble names first and fall back to the phone's geocoder when the server has no name.. A background retention worker purges location points, segments, and bubble events older than `LOCATION_RETENTION_DAYS` (default: `30`). Users can wipe their own history anytime via `DELETE /api/v1/me/history`.

## Map Presentation

- PhotoPins that would touch on screen merge into one shared pin: two overlapping photos, each with its activity badge, a "+N" counter for anyone else, and a "You & Ana +1" label. Zooming out merges pins and zooming in splits them. When merging, the pins slide into the shared pin and fade, and it lands with a springy overshoot and a little wobble on its tip; when splitting, the shared pin puffs and fades while each pin springs out to its spot, overshoots and settles with a tilt. Merged pins need 15% more room before they split again, so they don't flicker at the threshold. Tapping a shared pin of people within 60 m of each other opens a friend; tapping one that only merged because of the zoom zooms in until it splits.
- PhotoPins and the member strip show the activity as a glyph on its color (walk, run, drive, stop) instead of a plain dot. While someone walks, runs or drives (a fix from the last 10 minutes), their pin shows the current speed next to an animated badge: steps for walking and running, a rolling car for driving, with a sonar pulse. A shared pin shows a speed only when everyone in it is moving together.
- Bubble circles can be hidden from the map rail while the bubble icons stay; the choice is remembered on the device.
- Picking a journey in path history highlights its path with a halo, dims the rest of the range, narrows the timeline to that journey, and adds a journey chip before the 24h/3d/7d/30d range chips. A journey can be replayed as a smooth time-lapse (rounded corners, long stops squeezed, 10–30 s at 1x, with 2x and 4x). During a replay the camera keeps the moving dot centered in the visible map, the activity being replayed glows on the map and is highlighted (and scrolled into view) in the list, and the journey's path turns a quiet gray: only the trail the dot has already covered is drawn in each activity's color. Moving the map by hand stops following; a follow button brings the dot back.
- On phones, pressing play enters a focus mode: the tab bar hides and the history sheet shrinks to a compact player (journey name, controls, an "Activities" button and an end button), so the map gets the screen. Pulling the sheet up or tapping Activities brings the list back while the replay keeps going. When the replay ends (or is ended), the list returns and the camera frames the whole journey again.
- Android phones whose display is "zoomed" compared with an iPhone (fewer dp across for the same physical width, such as 393 dp on a 6.7" 440 dpi panel) scale the app's interface down by up to 12% so text and spacing have the same physical size and room as on iOS. The scale comes from the panel's real pixels per inch; tablets and the map itself are left alone, and the user's font size setting still applies.

## Bubble Map Spaces (Geofence Engine)

- Supports **personal private bubbles** (visible only to the creator; triggers only for friends actively sharing location with the creator in at least one mutual group) and **group-shared bubbles** (visible to all members of that private group, with per-member notification preferences).
- Anti-flap protection combines:
  - Spatial hysteresis buffer (`max(15m, accuracy_m)` outside the bubble radius required to confirm an exit after entry).
  - Per-bubble configurable cooldown (`cooldown_sec`, default 120s) tracked in `bubble_states`.
- Confirmed transitions write a `bubble_events` record, emit live WebSocket events, and dispatch APNs (iOS) / FCM (Android) push notifications.

## Notification Inbox & Member Chat

- `notifications` stores a per-user inbox (group invites, members joining, removals, bubble alerts) so nothing is lost while a device is offline; each user keeps at most 300 entries. Bubble alerts carry the bubble's name, icon, color and scope, who arrived or left, and where and when it happened, so the apps can show them as a timeline with "Show on map". New entries stream live as `notification.new` and are pushed via APNs/FCM when configured.
- Direct chat is only possible between active users who currently share at least one private group (`chat_threads` holds one thread per user pair; `chat_messages` holds the messages; `chat_reads` holds each participant's read watermark for unread counts and "Seen" receipts). Admins get no access to other people's conversations.
- Sends are idempotent through a client-generated `client_id`, so retries after flaky connections never duplicate messages. Live events: `chat.message`, `chat.read`, `chat.typing`, `chat.deleted`, `chat.cleared`.
- Removing a conversation is per user: `chat_reads.cleared_at` hides the thread and every message up to that moment for the person who removed it, while the other participant keeps the full history.
- Apps catch up over REST after every reconnect, de-duplicate alerts by id, and suppress alerts for the conversation currently on screen. Android keeps the realtime connection in the process kept alive by the location service (and polls once a minute if the socket drops); iOS releases the socket in the background and polls the inbox when background location updates wake the app, unless the user turns on *Live Background Updates*, which keeps location and the socket running. While a socket is down in the foreground, both apps poll every few seconds. True background push on iOS needs APNs (a paid Apple Developer account and a `.p8` key configured on the server).

## Location Update Cadence

- **Android**: the foreground location service runs in two modes. *Moving*: GPS fixes every 4 s while driving and every 8 s on foot (half that with high precision; the pace switches after three agreeing fixes), uploaded every ~25 m and at least every 30 s, and sent to the server in batches every 10 s while driving or 20 s on foot. *Still* (no movement for 3 minutes, or activity recognition reports still): low-power Wi-Fi/cell fixes every 2 minutes (1 minute with high precision) that double as heartbeats, so "last updated" stays within 5 minutes (2 minutes with high precision). Activity recognition reports once a minute and the realtime socket pings every 2 minutes; rough indoor fixes re-send the last precise position instead of being dropped by the server's accuracy filter. Google Activity Recognition switches back to GPS the moment the phone starts walking or driving and tells walking from driving even in traffic. The service restarts on app launch, after reboots and app updates, and from a 15-minute watchdog alarm; if Android refuses a background restart (no *Allow all the time* location access) a "Location sharing paused · Tap to resume" notification appears. Settings shows the live status and one-tap fixes for background location, physical activity and battery optimization.
- **iOS**: in the foreground, moves are reported by the distance filter (15 m, or 8 m with high precision) plus a heartbeat every 2 minutes (1 minute high precision). In the background iOS only wakes the app for significant location changes (~500 m) unless *Live Background Updates* is on (continuous updates at 30 m with automatic pausing; requires *Always* location permission).
