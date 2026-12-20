ALTER TABLE chat_threads
    ALTER COLUMN user_a DROP NOT NULL,
    ALTER COLUMN user_b DROP NOT NULL,
    ADD COLUMN group_id UUID UNIQUE REFERENCES groups(id) ON DELETE CASCADE,
    ADD CONSTRAINT chat_thread_kind CHECK (
        (group_id IS NULL AND user_a IS NOT NULL AND user_b IS NOT NULL)
        OR (group_id IS NOT NULL AND user_a IS NULL AND user_b IS NULL)
    );

INSERT INTO chat_threads (group_id, created_at) SELECT id, created_at FROM groups;

ALTER TABLE chat_reads ADD COLUMN muted BOOLEAN NOT NULL DEFAULT FALSE;

-- Membership is live, not a second roster to keep in sync. Leaving removes access
-- immediately; rejoining never reveals messages from before the new membership.
CREATE VIEW chat_participants AS
SELECT p.thread_id, p.user_id, p.peer_id, p.group_id,
       GREATEST(p.joined_at, r.cleared_at, 'epoch'::timestamptz) AS visible_after,
       r.last_read_at, COALESCE(r.muted, FALSE) AS muted
FROM (
    SELECT id AS thread_id, user_a AS user_id, user_b AS peer_id, group_id, NULL::timestamptz AS joined_at
    FROM chat_threads WHERE user_a IS NOT NULL
    UNION ALL
    SELECT id, user_b, user_a, group_id, NULL::timestamptz
    FROM chat_threads WHERE user_b IS NOT NULL
    UNION ALL
    SELECT t.id, gm.user_id, NULL::uuid, t.group_id, gm.joined_at
    FROM chat_threads t JOIN group_members gm ON gm.group_id = t.group_id
) p
LEFT JOIN chat_reads r ON r.thread_id = p.thread_id AND r.user_id = p.user_id;

CREATE TABLE chat_reactions (
    message_id UUID NOT NULL REFERENCES chat_messages(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    emoji TEXT NOT NULL,
    PRIMARY KEY (message_id, user_id)
);
