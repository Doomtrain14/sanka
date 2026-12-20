-- OAuth / OIDC external identities (Sign in with Apple, Sign in with Google).
-- OAuth-only accounts store password_hash = '' so password login is rejected while
-- passwordless account deletion uses an explicit confirmation flow.
CREATE TABLE user_identities (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider TEXT NOT NULL CHECK (provider IN ('apple', 'google')),
    provider_subject TEXT NOT NULL,
    email TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (provider, provider_subject)
);

CREATE INDEX idx_user_identities_user ON user_identities (user_id);
