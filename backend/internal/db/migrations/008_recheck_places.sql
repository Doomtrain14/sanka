-- Re-resolve cached places that missed enclosing malls/retail buildings or had no inside match.
UPDATE place_cache
SET resolved_at = NOW() - INTERVAL '400 days'
WHERE NOT inside OR kind NOT IN ('mall');
