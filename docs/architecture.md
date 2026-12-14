# Sanka Architecture & Zero-Trust Privacy Model

## Overview

Sanka is composed of four tightly integrated parts:
1. **Go API & Real-Time Server (`backend/`)**: Single static binary handling REST APIs, real-time WebSockets, embedded web invite signup (`GET /invite/{token}`), PostGIS activity path segmentation, bubble geofence evaluation, and push notification dispatch.
2. **PostgreSQL 16 + PostGIS 3.4**: Stores users, invite tokens, private groups, geospatial location points (`GEOGRAPHY(Point, 4326)`), segmented activity routes, device status snapshots, and bubble geofences.
3. **Redis 7**: Powers WebSocket pub/sub fan-out, geofence transition state caching, live online presence, and rate limiting.
4. **Native Mobile Apps (`ios/` & `android/`)**: Native SwiftUI (iOS/iPadOS) and Kotlin/Jetpack Compose (Android phones & tablets) apps using MapLibre Native + OpenFreeMap/OSM vector tiles, native background location + activity recognition, offline point queueing, and adaptive tablet layouts.

## Zero-Trust Admin Privacy Model

Admin privileges in Sanka are strictly scoped to **identity and server lifecycle**:
- Creating, listing, and revoking **user creation links** (`user_invites`).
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
