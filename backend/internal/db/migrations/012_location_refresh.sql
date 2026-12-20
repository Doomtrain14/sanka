-- A registration grants permission to answer one outstanding live query, not to read the account.
CREATE TABLE location_refresh_devices (
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id TEXT NOT NULL,
    credential_hash TEXT,
    location_token TEXT,
    requested_at TIMESTAMPTZ,
    request_id UUID UNIQUE,
    viewer_id UUID REFERENCES users(id) ON DELETE SET NULL,
    group_id UUID REFERENCES groups(id) ON DELETE SET NULL,
    PRIMARY KEY (user_id, device_id)
);

ALTER TABLE device_status ADD COLUMN battery_recorded_at TIMESTAMPTZ;
ALTER TABLE user_latest_locations ADD COLUMN activity_recorded_at TIMESTAMPTZ;
