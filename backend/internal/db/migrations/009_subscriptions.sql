-- Subscriptions & Group/Circle Pass entitlements for Sanka Cloud (unused when BILLING_ENABLED=false)
CREATE TABLE subscriptions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider TEXT NOT NULL CHECK (provider IN ('apple', 'google', 'manual')),
    product_id TEXT NOT NULL,
    original_transaction_id TEXT NOT NULL UNIQUE,
    tier TEXT NOT NULL CHECK (tier IN ('pro_individual', 'pro_circle')),
    status TEXT NOT NULL CHECK (status IN ('active', 'grace_period', 'expired', 'revoked')),
    environment TEXT NOT NULL DEFAULT 'Production',
    expires_at TIMESTAMPTZ,
    circle_group_id UUID REFERENCES groups(id) ON DELETE SET NULL,
    auto_renew BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_subscriptions_user_status ON subscriptions (user_id, status, expires_at DESC);
CREATE INDEX idx_subscriptions_circle_group ON subscriptions (circle_group_id) WHERE circle_group_id IS NOT NULL;
