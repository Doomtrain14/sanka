-- Places now know when a point is inside a mall, campus or park (asked through Overpass): inside a
-- big mall the nearest geocoder results are its shops, never the mall itself. Cached cells are
-- marked stale so they are looked up again in the background; their old names show until then.
ALTER TABLE place_cache ADD COLUMN IF NOT EXISTS inside BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE place_cache SET resolved_at = NOW() - INTERVAL '400 days';