-- Admin self-only fake location override.
-- DEBUGGING / TESTING ONLY: Retained server-side for debugging, QA testing, Web Admin,
-- and backward compatibility with earlier debug app builds (<= v0.1.71). Consumer iOS
-- and Android apps no longer expose fake location controls.
-- Stored separately from standard location/user responses so other users (including older app versions)
-- receive standard location payloads with zero protocol changes or detectable markers.
CREATE TABLE user_fake_locations (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_m DOUBLE PRECISION NOT NULL DEFAULT 10.0,
    altitude_m DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    activity_type TEXT NOT NULL DEFAULT 'stationary' CHECK (activity_type IN ('stationary', 'walking', 'running', 'driving')),
    label TEXT NOT NULL DEFAULT '',
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_user_fake_locations_enabled ON user_fake_locations (enabled) WHERE enabled = TRUE;
