package billing

import (
	"context"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var (
	ErrBillingDisabled   = errors.New("billing is not enabled on this server")
	ErrUpgradeRequired   = errors.New("upgrade to Sanka Pro to unlock this feature")
	ErrInvalidReceipt    = errors.New("invalid or unverifiable purchase receipt")
	ErrNoCirclePass      = errors.New("an active Circle Pass subscription is required")
	ErrGroupNotMember    = errors.New("you must be a member of that group to boost it")
	ErrCircleGroupTooBig = errors.New("circle pass supports groups up to the member limit")
)

const (
	TierFree          = "free"
	TierProIndividual = "pro_individual"
	TierProCircle     = "pro_circle"
	TierCircleMember  = "circle_member"
	TierUnlimited     = "unlimited"
)

type Config struct {
	Enabled          bool
	FreeHistoryDays  int
	ProHistoryDays   int
	FreeMaxGroups    int
	FreeMaxBubbles   int
	CircleMaxMembers int
	AppleBundleID    string
	AllowSandbox     bool
}

type Entitlements struct {
	BillingEnabled   bool       `json:"billing_enabled"`
	Tier             string     `json:"tier"`
	IsPro            bool       `json:"is_pro"`
	ProductID        string     `json:"product_id,omitempty"`
	Status           string     `json:"status,omitempty"`
	AutoRenew        bool       `json:"auto_renew,omitempty"`
	ExpiresAt        *time.Time `json:"expires_at,omitempty"`
	CircleGroupID    *uuid.UUID `json:"circle_group_id,omitempty"`
	HistoryDays      int        `json:"history_days"`
	MaxGroups        int        `json:"max_groups"`  // 0 = unlimited
	MaxBubbles       int        `json:"max_bubbles"` // 0 = unlimited
	CircleMaxMembers int        `json:"circle_max_members"`
}

type Service struct {
	pool *pgxpool.Pool
	mu   sync.RWMutex
	cfg  Config
}

func NewService(pool *pgxpool.Pool, cfg Config) *Service {
	if cfg.FreeHistoryDays < 1 {
		cfg.FreeHistoryDays = 3
	}
	if cfg.ProHistoryDays < cfg.FreeHistoryDays {
		cfg.ProHistoryDays = 30
	}
	if cfg.FreeMaxGroups < 1 {
		cfg.FreeMaxGroups = 2
	}
	if cfg.FreeMaxBubbles < 1 {
		cfg.FreeMaxBubbles = 2
	}
	if cfg.CircleMaxMembers < 2 {
		cfg.CircleMaxMembers = 6
	}
	return &Service{pool: pool, cfg: cfg}
}

func (s *Service) Enabled() bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg.Enabled
}

func (s *Service) FreeHistoryDays() int {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg.FreeHistoryDays
}

func (s *Service) ProHistoryDays() int {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg.ProHistoryDays
}

func (s *Service) Settings() Config {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg
}

// UpdateLimits applies live admin-configured tier limits safely at runtime.
func (s *Service) UpdateLimits(freeHistoryDays, proHistoryDays, freeMaxGroups, freeMaxBubbles, circleMaxMembers *int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if freeHistoryDays != nil && *freeHistoryDays >= 1 && *freeHistoryDays <= 365 {
		s.cfg.FreeHistoryDays = *freeHistoryDays
	}
	if proHistoryDays != nil && *proHistoryDays >= 1 && *proHistoryDays <= 365 {
		s.cfg.ProHistoryDays = *proHistoryDays
	}
	if s.cfg.ProHistoryDays < s.cfg.FreeHistoryDays {
		s.cfg.ProHistoryDays = s.cfg.FreeHistoryDays
	}
	if freeMaxGroups != nil && *freeMaxGroups >= 1 && *freeMaxGroups <= 100 {
		s.cfg.FreeMaxGroups = *freeMaxGroups
	}
	if freeMaxBubbles != nil && *freeMaxBubbles >= 1 && *freeMaxBubbles <= 100 {
		s.cfg.FreeMaxBubbles = *freeMaxBubbles
	}
	if circleMaxMembers != nil && *circleMaxMembers >= 2 && *circleMaxMembers <= 50 {
		s.cfg.CircleMaxMembers = *circleMaxMembers
	}
}

// ApplySavedSettings overlays persisted admin server_settings values onto billing limits at boot.
func (s *Service) ApplySavedSettings(saved map[string]string) {
	parseOpt := func(key string) *int {
		if raw, ok := saved[key]; ok {
			if n, err := strconv.Atoi(strings.TrimSpace(raw)); err == nil {
				return &n
			}
		}
		return nil
	}
	s.UpdateLimits(
		parseOpt("free_history_days"),
		parseOpt("pro_history_days"),
		parseOpt("free_max_groups"),
		parseOpt("free_max_bubbles"),
		parseOpt("circle_max_members"),
	)
}

// SetManualSubscription lets an admin grant or revoke a manual Pro or Circle Pass entitlement.
func (s *Service) SetManualSubscription(ctx context.Context, userID uuid.UUID, tier string, durationDays int) (*Entitlements, error) {
	txID := "manual:" + userID.String()
	switch strings.ToLower(strings.TrimSpace(tier)) {
	case "", TierFree:
		if _, err := s.pool.Exec(ctx, `
			UPDATE subscriptions
			SET status = 'revoked', auto_renew = FALSE, updated_at = NOW()
			WHERE user_id = $1 AND provider = 'manual' AND status IN ('active', 'grace_period')
		`, userID); err != nil {
			return nil, err
		}
		return s.GetEntitlements(ctx, userID)
	case TierProIndividual, TierProCircle:
		var expiresAt *time.Time
		if durationDays > 0 {
			t := time.Now().UTC().Add(time.Duration(durationDays) * 24 * time.Hour)
			expiresAt = &t
		}
		productID := "manual." + tier
		if err := s.UpsertSubscription(ctx, userID, "manual", productID, txID, tier, "active", "Manual", expiresAt, false); err != nil {
			return nil, err
		}
		return s.GetEntitlements(ctx, userID)
	default:
		return nil, fmt.Errorf("invalid subscription tier %q", tier)
	}
}

// ProductTier maps StoreKit / Play product identifiers to a Sanka subscription tier.
func ProductTier(productID string) (string, bool) {
	id := strings.ToLower(strings.TrimSpace(productID))
	switch {
	case strings.Contains(id, "circle") || strings.Contains(id, "group") || strings.Contains(id, "family"):
		return TierProCircle, true
	case strings.Contains(id, "pro"):
		return TierProIndividual, true
	default:
		return "", false
	}
}

func (s *Service) GetEntitlements(ctx context.Context, userID uuid.UUID) (*Entitlements, error) {
	if !s.cfg.Enabled {
		return &Entitlements{
			BillingEnabled:   false,
			Tier:             TierUnlimited,
			IsPro:            true,
			HistoryDays:      s.cfg.ProHistoryDays,
			MaxGroups:        0,
			MaxBubbles:       0,
			CircleMaxMembers: s.cfg.CircleMaxMembers,
		}, nil
	}

	// 1. Check user's own active subscription first (prefer pro_circle over pro_individual).
	var subTier, productID, status string
	var autoRenew bool
	var expiresAt *time.Time
	var circleGroupID *uuid.UUID
	err := s.pool.QueryRow(ctx, `
		SELECT tier, product_id, status, auto_renew, expires_at, circle_group_id
		FROM subscriptions
		WHERE user_id = $1
		  AND status IN ('active', 'grace_period')
		  AND (expires_at IS NULL OR expires_at > NOW())
		ORDER BY CASE tier WHEN 'pro_circle' THEN 0 ELSE 1 END, expires_at DESC NULLS FIRST
		LIMIT 1
	`, userID).Scan(&subTier, &productID, &status, &autoRenew, &expiresAt, &circleGroupID)
	if err == nil {
		return &Entitlements{
			BillingEnabled:   true,
			Tier:             subTier,
			IsPro:            true,
			ProductID:        productID,
			Status:           status,
			AutoRenew:        autoRenew,
			ExpiresAt:        expiresAt,
			CircleGroupID:    circleGroupID,
			HistoryDays:      s.cfg.ProHistoryDays,
			MaxGroups:        0,
			MaxBubbles:       0,
			CircleMaxMembers: s.cfg.CircleMaxMembers,
		}, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}

	// 2. Check if any group the user belongs to is boosted by an active Circle Pass.
	var boostedGroupID uuid.UUID
	var circleExpires *time.Time
	err = s.pool.QueryRow(ctx, `
		SELECT s.circle_group_id, s.expires_at
		FROM subscriptions s
		JOIN group_members gm ON gm.group_id = s.circle_group_id AND gm.user_id = $1
		WHERE s.tier = 'pro_circle'
		  AND s.status IN ('active', 'grace_period')
		  AND (s.expires_at IS NULL OR s.expires_at > NOW())
		  AND s.circle_group_id IS NOT NULL
		  AND (
			SELECT COUNT(*) FROM group_members gm2
			WHERE gm2.group_id = s.circle_group_id AND gm2.joined_at <= gm.joined_at
		  ) <= $2
		ORDER BY s.expires_at DESC NULLS FIRST
		LIMIT 1
	`, userID, s.cfg.CircleMaxMembers).Scan(&boostedGroupID, &circleExpires)
	if err == nil {
		return &Entitlements{
			BillingEnabled:   true,
			Tier:             TierCircleMember,
			IsPro:            true,
			Status:           "active",
			ExpiresAt:        circleExpires,
			CircleGroupID:    &boostedGroupID,
			HistoryDays:      s.cfg.ProHistoryDays,
			MaxGroups:        0,
			MaxBubbles:       0,
			CircleMaxMembers: s.cfg.CircleMaxMembers,
		}, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}

	// 3. Free tier.
	return &Entitlements{
		BillingEnabled:   true,
		Tier:             TierFree,
		IsPro:            false,
		HistoryDays:      s.cfg.FreeHistoryDays,
		MaxGroups:        s.cfg.FreeMaxGroups,
		MaxBubbles:       s.cfg.FreeMaxBubbles,
		CircleMaxMembers: s.cfg.CircleMaxMembers,
	}, nil
}

func (s *Service) CanCreateGroup(ctx context.Context, userID uuid.UUID) error {
	if !s.cfg.Enabled {
		return nil
	}
	ent, err := s.GetEntitlements(ctx, userID)
	if err != nil {
		return err
	}
	if ent.IsPro || ent.MaxGroups <= 0 {
		return nil
	}
	var count int
	if err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM group_members WHERE user_id = $1`, userID).Scan(&count); err != nil {
		return err
	}
	if count >= ent.MaxGroups {
		return fmt.Errorf("%w: Free plan includes up to %d groups", ErrUpgradeRequired, ent.MaxGroups)
	}
	return nil
}

func (s *Service) CanCreateBubble(ctx context.Context, userID uuid.UUID) error {
	if !s.cfg.Enabled {
		return nil
	}
	ent, err := s.GetEntitlements(ctx, userID)
	if err != nil {
		return err
	}
	if ent.IsPro || ent.MaxBubbles <= 0 {
		return nil
	}
	var count int
	if err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM bubbles WHERE owner_user_id = $1`, userID).Scan(&count); err != nil {
		return err
	}
	if count >= ent.MaxBubbles {
		return fmt.Errorf("%w: Free plan includes up to %d Bubbles", ErrUpgradeRequired, ent.MaxBubbles)
	}
	return nil
}

func (s *Service) SetCircleGroup(ctx context.Context, userID, groupID uuid.UUID) (*Entitlements, error) {
	if !s.cfg.Enabled {
		return nil, ErrBillingDisabled
	}

	var isMember bool
	if err := s.pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2)`, groupID, userID).Scan(&isMember); err != nil {
		return nil, err
	}
	if !isMember {
		return nil, ErrGroupNotMember
	}

	var memberCount int
	if err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM group_members WHERE group_id = $1`, groupID).Scan(&memberCount); err != nil {
		return nil, err
	}
	if memberCount > s.cfg.CircleMaxMembers {
		return nil, fmt.Errorf("%w (max %d members)", ErrCircleGroupTooBig, s.cfg.CircleMaxMembers)
	}

	tag, err := s.pool.Exec(ctx, `
		UPDATE subscriptions
		SET circle_group_id = $2, updated_at = NOW()
		WHERE user_id = $1
		  AND tier = 'pro_circle'
		  AND status IN ('active', 'grace_period')
		  AND (expires_at IS NULL OR expires_at > NOW())
	`, userID, groupID)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() == 0 {
		return nil, ErrNoCirclePass
	}
	return s.GetEntitlements(ctx, userID)
}

func (s *Service) UpsertSubscription(ctx context.Context, userID uuid.UUID, provider, productID, origTxID, tier, status, env string, expiresAt *time.Time, autoRenew bool) error {
	_, err := s.pool.Exec(ctx, `
		INSERT INTO subscriptions (user_id, provider, product_id, original_transaction_id, tier, status, environment, expires_at, auto_renew)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
		ON CONFLICT (original_transaction_id) DO UPDATE SET
			product_id  = EXCLUDED.product_id,
			tier        = EXCLUDED.tier,
			status      = EXCLUDED.status,
			environment = EXCLUDED.environment,
			expires_at  = EXCLUDED.expires_at,
			auto_renew  = EXCLUDED.auto_renew,
			updated_at  = NOW()
	`, userID, provider, productID, origTxID, tier, status, env, expiresAt, autoRenew)
	return err
}

func (s *Service) UpdateByOriginalTransactionID(ctx context.Context, origTxID, productID, tier, status, env string, expiresAt *time.Time, autoRenew *bool) error {
	_, err := s.pool.Exec(ctx, `
		UPDATE subscriptions
		SET product_id  = COALESCE(NULLIF($2, ''), product_id),
		    tier        = COALESCE(NULLIF($3, ''), tier),
		    status      = $4,
		    environment = COALESCE(NULLIF($5, ''), environment),
		    expires_at  = COALESCE($6, expires_at),
		    auto_renew  = COALESCE($7, auto_renew),
		    updated_at  = NOW()
		WHERE original_transaction_id = $1
	`, origTxID, productID, tier, status, env, expiresAt, autoRenew)
	return err
}

// ActiveProUserIDs returns every user currently entitled to Pro retention (own sub or boosted Circle group).
func (s *Service) ActiveProUserIDs(ctx context.Context) ([]uuid.UUID, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT DISTINCT u_id FROM (
			SELECT user_id AS u_id
			FROM subscriptions
			WHERE status IN ('active', 'grace_period')
			  AND (expires_at IS NULL OR expires_at > NOW())
			UNION
			SELECT gm.user_id AS u_id
			FROM subscriptions s
			JOIN group_members gm ON gm.group_id = s.circle_group_id
			WHERE s.tier = 'pro_circle'
			  AND s.status IN ('active', 'grace_period')
			  AND (s.expires_at IS NULL OR s.expires_at > NOW())
			  AND s.circle_group_id IS NOT NULL
			  AND (
				SELECT COUNT(*) FROM group_members gm2
				WHERE gm2.group_id = s.circle_group_id AND gm2.joined_at <= gm.joined_at
			  ) <= $1
		) active_pro
	`, s.cfg.CircleMaxMembers)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	ids := make([]uuid.UUID, 0)
	for rows.Next() {
		var id uuid.UUID
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		ids = append(ids, id)
	}
	return ids, rows.Err()
}
