CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Users: first user bootstrapped becomes admin; privacy defaults enforce explicit group sharing
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username TEXT NOT NULL UNIQUE,
    display_name TEXT NOT NULL,
    avatar_color TEXT NOT NULL DEFAULT '#0D9488',
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('admin', 'member')),
    is_bootstrap_admin BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    global_sharing_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    sharing_paused_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX idx_users_single_bootstrap_admin
    ON users (is_bootstrap_admin)
    WHERE is_bootstrap_admin = TRUE;

CREATE INDEX idx_users_username_lower ON users (LOWER(username));

-- Rotating refresh tokens (stored as SHA-256 hex hashes)
CREATE TABLE refresh_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash TEXT NOT NULL UNIQUE,
    device_id TEXT NOT NULL DEFAULT '',
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id);

-- Admin user-creation invite links
CREATE TABLE user_invites (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash TEXT NOT NULL UNIQUE,
    short_code TEXT NOT NULL UNIQUE,
    created_by_admin_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    label TEXT NOT NULL DEFAULT '',
    max_uses INT NOT NULL DEFAULT 1 CHECK (max_uses >= 1),
    use_count INT NOT NULL DEFAULT 0 CHECK (use_count >= 0),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_user_invites_active ON user_invites (expires_at) WHERE revoked_at IS NULL;

-- Strictly private groups (never publicly discoverable)
CREATE TABLE groups (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name TEXT NOT NULL,
    icon TEXT NOT NULL DEFAULT 'people',
    accent_color TEXT NOT NULL DEFAULT '#0D9488',
    created_by UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE group_members (
    group_id UUID NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'member')),
    sharing_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (group_id, user_id)
);

CREATE INDEX idx_group_members_user ON group_members (user_id);
CREATE INDEX idx_group_members_group_sharing ON group_members (group_id, sharing_enabled);

-- Consent-based group invitations (username invite OR expiring join code)
CREATE TABLE group_invites (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id UUID NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
    invited_by UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    target_user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    join_code TEXT UNIQUE,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'accepted', 'declined', 'revoked')),
    max_uses INT NOT NULL DEFAULT 1,
    use_count INT NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_group_invites_target ON group_invites (target_user_id, status);
CREATE INDEX idx_group_invites_group ON group_invites (group_id, status);

-- Raw filtered GPS + activity points (retained for LOCATION_RETENTION_DAYS)
CREATE TABLE location_points (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    geom GEOGRAPHY(Point, 4326) NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_m DOUBLE PRECISION NOT NULL DEFAULT 0,
    altitude_m DOUBLE PRECISION NOT NULL DEFAULT 0,
    speed_mps DOUBLE PRECISION NOT NULL DEFAULT 0,
    heading_deg DOUBLE PRECISION NOT NULL DEFAULT 0,
    activity_type TEXT NOT NULL DEFAULT 'unknown' CHECK (activity_type IN ('stationary', 'walking', 'running', 'cycling', 'driving', 'transit', 'unknown')),
    activity_confidence TEXT NOT NULL DEFAULT 'low' CHECK (activity_confidence IN ('low', 'medium', 'high')),
    recorded_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_location_points_user_time ON location_points (user_id, recorded_at DESC);
CREATE INDEX idx_location_points_recorded_at ON location_points (recorded_at);
CREATE INDEX idx_location_points_geom ON location_points USING GIST (geom);

-- Latest cached point per user for ultra-fast live map queries
CREATE TABLE user_latest_locations (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    geom GEOGRAPHY(Point, 4326) NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_m DOUBLE PRECISION NOT NULL DEFAULT 0,
    altitude_m DOUBLE PRECISION NOT NULL DEFAULT 0,
    speed_mps DOUBLE PRECISION NOT NULL DEFAULT 0,
    heading_deg DOUBLE PRECISION NOT NULL DEFAULT 0,
    activity_type TEXT NOT NULL DEFAULT 'unknown',
    activity_confidence TEXT NOT NULL DEFAULT 'low',
    recorded_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Basic device telemetry shared only with authorized mutual group members
CREATE TABLE device_status (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT NOT NULL DEFAULT '',
    device_model TEXT NOT NULL DEFAULT '',
    os_name TEXT NOT NULL DEFAULT '',
    os_version TEXT NOT NULL DEFAULT '',
    app_version TEXT NOT NULL DEFAULT '',
    battery_level INT NOT NULL DEFAULT -1 CHECK (battery_level >= -1 AND battery_level <= 100),
    is_charging BOOLEAN NOT NULL DEFAULT FALSE,
    low_power_mode BOOLEAN NOT NULL DEFAULT FALSE,
    network_type TEXT NOT NULL DEFAULT 'unknown' CHECK (network_type IN ('wifi', 'cellular_5g', 'cellular_lte', 'cellular', 'offline', 'unknown')),
    location_permission TEXT NOT NULL DEFAULT 'unknown' CHECK (location_permission IN ('always', 'when_in_use', 'denied', 'approximate', 'unknown')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- APNs & FCM push notification tokens
CREATE TABLE push_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT NOT NULL,
    platform TEXT NOT NULL CHECK (platform IN ('ios', 'android')),
    token TEXT NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, device_id)
);

CREATE INDEX idx_push_tokens_user ON push_tokens (user_id);

-- Bubble Map Spaces (personal private bubbles & group-shared places)
CREATE TABLE bubbles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    scope TEXT NOT NULL CHECK (scope IN ('personal', 'group')),
    group_id UUID REFERENCES groups(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    icon TEXT NOT NULL DEFAULT 'pin',
    color TEXT NOT NULL DEFAULT '#0D9488',
    center GEOGRAPHY(Point, 4326) NOT NULL,
    center_lat DOUBLE PRECISION NOT NULL,
    center_lng DOUBLE PRECISION NOT NULL,
    radius_m DOUBLE PRECISION NOT NULL CHECK (radius_m >= 50 AND radius_m <= 10000),
    trigger_on_enter BOOLEAN NOT NULL DEFAULT TRUE,
    trigger_on_exit BOOLEAN NOT NULL DEFAULT TRUE,
    cooldown_sec INT NOT NULL DEFAULT 120 CHECK (cooldown_sec >= 10 AND cooldown_sec <= 3600),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CHECK ((scope = 'personal' AND group_id IS NULL) OR (scope = 'group' AND group_id IS NOT NULL))
);

CREATE INDEX idx_bubbles_owner ON bubbles (owner_user_id);
CREATE INDEX idx_bubbles_group ON bubbles (group_id) WHERE group_id IS NOT NULL;
CREATE INDEX idx_bubbles_center ON bubbles USING GIST (center);

-- Per-user notification preferences for group bubbles, and optional target filter for personal bubbles
CREATE TABLE bubble_subscriptions (
    bubble_id UUID NOT NULL REFERENCES bubbles(id) ON DELETE CASCADE,
    subscriber_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    notify_on_enter BOOLEAN NOT NULL DEFAULT TRUE,
    notify_on_exit BOOLEAN NOT NULL DEFAULT TRUE,
    muted BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (bubble_id, subscriber_user_id)
);

CREATE TABLE personal_bubble_targets (
    bubble_id UUID NOT NULL REFERENCES bubbles(id) ON DELETE CASCADE,
    watched_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    PRIMARY KEY (bubble_id, watched_user_id)
);

-- Hysteresis state per (bubble, tracked subject)
CREATE TABLE bubble_states (
    bubble_id UUID NOT NULL REFERENCES bubbles(id) ON DELETE CASCADE,
    subject_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    is_inside BOOLEAN NOT NULL DEFAULT FALSE,
    last_transition_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (bubble_id, subject_user_id)
);

-- Recorded bubble enter/exit alerts
CREATE TABLE bubble_events (
    id BIGSERIAL PRIMARY KEY,
    bubble_id UUID NOT NULL REFERENCES bubbles(id) ON DELETE CASCADE,
    subject_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    recipient_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    event_type TEXT NOT NULL CHECK (event_type IN ('enter', 'exit')),
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    triggered_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_bubble_events_recipient ON bubble_events (recipient_user_id, triggered_at DESC);
CREATE INDEX idx_bubble_events_triggered_at ON bubble_events (triggered_at);
