-- Cellular generation detail for member device chips (5G / 4G / 3G / E).
ALTER TABLE device_status DROP CONSTRAINT IF EXISTS device_status_network_type_check;
ALTER TABLE device_status ADD CONSTRAINT device_status_network_type_check
    CHECK (network_type IN ('wifi', 'cellular_5g', 'cellular_lte', 'cellular_3g', 'cellular_2g', 'cellular', 'offline', 'unknown'));

-- Lets each participant remove a conversation from their own inbox; older messages stay hidden for them.
ALTER TABLE chat_reads ADD COLUMN IF NOT EXISTS cleared_at TIMESTAMPTZ;