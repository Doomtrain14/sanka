-- Establishments are now also looked up through Nominatim's POI layer and may be named from up
-- to ~350 m away ("near X"), so cells cached without one are looked up again.
ALTER TABLE place_cache ADD COLUMN IF NOT EXISTS dist_m INTEGER NOT NULL DEFAULT 0;
DELETE FROM place_cache WHERE name = '';