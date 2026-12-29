-- Admin self-only fake journey simulation.
-- DEBUGGING / TESTING ONLY: Retained server-side for debugging, QA testing, Web Admin,
-- and backward compatibility with earlier debug app builds (<= v0.1.71). Consumer iOS
-- and Android apps no longer expose fake journey controls.
-- Stored separately from standard location/user responses so other users (including older app versions)
-- receive completely standard live location updates, path history polylines, and timeline entries.
CREATE TABLE user_fake_journeys (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'completed', 'cancelled')),
    from_latitude DOUBLE PRECISION NOT NULL,
    from_longitude DOUBLE PRECISION NOT NULL,
    from_label TEXT NOT NULL DEFAULT '',
    to_latitude DOUBLE PRECISION NOT NULL,
    to_longitude DOUBLE PRECISION NOT NULL,
    to_label TEXT NOT NULL DEFAULT '',
    activity_type TEXT NOT NULL DEFAULT 'driving' CHECK (activity_type IN ('walking', 'running', 'driving')),
    avg_speed_kmh DOUBLE PRECISION NOT NULL,
    distance_m DOUBLE PRECISION NOT NULL,
    duration_sec INTEGER NOT NULL,
    hold_at_destination BOOLEAN NOT NULL DEFAULT TRUE,
    route_points JSONB NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    eta_at TIMESTAMPTZ NOT NULL,
    last_emitted_sec DOUBLE PRECISION NOT NULL DEFAULT -1,
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_user_fake_journeys_active ON user_fake_journeys (status) WHERE status = 'active';
