-- Phase 3 Safety Alerts preferences, deduplication cooldowns, and SOS event log.
CREATE TABLE user_safety_alert_prefs (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    low_battery_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    low_battery_threshold INTEGER NOT NULL DEFAULT 15 CHECK (low_battery_threshold BETWEEN 5 AND 50),
    inactivity_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    inactivity_hours INTEGER NOT NULL DEFAULT 12 CHECK (inactivity_hours BETWEEN 2 AND 72),
    high_speed_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    high_speed_kmh INTEGER NOT NULL DEFAULT 120 CHECK (high_speed_kmh BETWEEN 40 AND 200),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE safety_alert_cooldowns (
    recipient_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    subject_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    alert_type TEXT NOT NULL CHECK (alert_type IN ('battery_low', 'inactivity', 'high_speed', 'sos')),
    last_sent_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (recipient_user_id, subject_user_id, alert_type)
);

CREATE TABLE sos_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    group_id UUID REFERENCES groups(id) ON DELETE SET NULL,
    latitude DOUBLE PRECISION,
    longitude DOUBLE PRECISION,
    message TEXT NOT NULL DEFAULT '',
    priority BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_sos_events_user_created ON sos_events (user_id, created_at DESC);
