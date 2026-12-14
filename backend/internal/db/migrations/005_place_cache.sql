-- Reverse-geocoded place names for the activity timeline, cached per ~55 m grid cell
-- (see internal/places). Empty names are cached too so empty areas are not looked up again.
CREATE TABLE IF NOT EXISTS place_cache (
    cell TEXT PRIMARY KEY,
    name TEXT NOT NULL DEFAULT '',
    kind TEXT NOT NULL DEFAULT '',
    street TEXT NOT NULL DEFAULT '',
    area TEXT NOT NULL DEFAULT '',
    city TEXT NOT NULL DEFAULT '',
    resolved_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
