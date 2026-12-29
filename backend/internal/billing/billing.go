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
	ErrUpgradeRequired   = errors.New("upgrade your Sanka plan to unlock this feature")
	ErrInvalidReceipt    = errors.New("invalid or unverifiable purchase receipt")
	ErrNoCirclePass      = errors.New("an active Sanka Pro family subscription is required")
	ErrGroupNotMember    = errors.New("you must be a member of that group to boost it")
	ErrCircleGroupTooBig = errors.New("Sanka Pro covers groups up to the member limit")
)

const (
	TierFree          = "free"
	TierProIndividual = "pro_individual" // User-facing name: Sanka Plus (1 user)
	TierProCircle     = "pro_circle"     // User-facing name: Sanka Pro (1 circle up to 10 members)
	TierCircleMember  = "circle_member"  // Member covered by someone else's Sanka Pro circle
	TierUnlimited     = "unlimited"
)

type Config struct {
	Enabled                      bool
	FreeHistoryDays              int
	FreeFriendHistoryDays        int
	PlusHistoryDays              int
	ProHistoryDays               int
	FreeMaxGroups                int
	FreeMaxBubbles               int
	PlusMaxBubbles               int
	CircleMaxMembers             int
	AppleBundleID                string
	AllowSandbox                 bool
	GooglePlayPackageName        string
	GooglePlayServiceAccountFile string
	GooglePlayServiceAccountJSON string
	GooglePlayRTDNToken          string
}

type Entitlements struct {
	BillingEnabled    bool       `json:"billing_enabled"`
	Tier              string     `json:"tier"`
	TierDisplayName   string     `json:"tier_display_name"`
	IsPro             bool       `json:"is_pro"`
	IsPlus            bool       `json:"is_plus"`
	IsFamilyPro       bool       `json:"is_family_pro"`
	ProductID         string     `json:"product_id,omitempty"`
	Status            string     `json:"status,omitempty"`
	AutoRenew         bool       `json:"auto_renew,omitempty"`
	ExpiresAt         *time.Time `json:"expires_at,omitempty"`
	CircleGroupID     *uuid.UUID `json:"circle_group_id,omitempty"`
	HistoryDays       int        `json:"history_days"`
	FriendHistoryDays int        `json:"friend_history_days"`
	MaxGroups         int        `json:"max_groups"`  // 0 = unlimited
	MaxBubbles        int        `json:"max_bubbles"` // 0 = unlimited
	CircleMaxMembers  int        `json:"circle_max_members"`
	CanReplayOwn      bool       `json:"can_replay_own"`
	CanReplayFriends  bool       `json:"can_replay_friends"`
	ReplayDays        int        `json:"replay_days"`
	CanBatteryAlerts  bool       `json:"can_battery_alerts"`
	CanDrivingReports bool       `json:"can_driving_reports"`
	CanPrioritySOS    bool       `json:"can_priority_sos"`
	CanCustomIcons    bool       `json:"can_custom_icons"`
}

type Service struct {
	pool *pgxpool.Pool
	mu   sync.RWMutex
	cfg  Config

	gplayMu          sync.Mutex
	gplayAccessToken string
	gplayTokenExp    time.Time
	gplayAPIBase     string
	gplayTokenURL    string
}

func NewService(pool *pgxpool.Pool, cfg Config) *Service {
	if cfg.FreeHistoryDays < 1 {
		cfg.FreeHistoryDays = 2
	}
	if cfg.FreeFriendHistoryDays < 1 {
		cfg.FreeFriendHistoryDays = 1
	}
	if cfg.PlusHistoryDays < cfg.FreeHistoryDays {
		cfg.PlusHistoryDays = 30
	}
	if cfg.ProHistoryDays < cfg.PlusHistoryDays {
		cfg.ProHistoryDays = 90
	}
	if cfg.FreeMaxGroups < 1 {
		cfg.FreeMaxGroups = 1
	}
	if cfg.FreeMaxBubbles < 1 {
		cfg.FreeMaxBubbles = 1
	}
	if cfg.PlusMaxBubbles < cfg.FreeMaxBubbles {
		cfg.PlusMaxBubbles = 5
	}
	if cfg.CircleMaxMembers < 2 {
		cfg.CircleMaxMembers = 10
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

func (s *Service) PlusHistoryDays() int {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cfg.PlusHistoryDays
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
	s.UpdateAllLimits(freeHistoryDays, nil, nil, proHistoryDays, freeMaxGroups, freeMaxBubbles, nil, circleMaxMembers)
}

// UpdateAllLimits updates all Free, Sanka Plus, and Sanka Pro tier limits at runtime.
func (s *Service) UpdateAllLimits(
	freeHistoryDays, freeFriendHistoryDays, plusHistoryDays, proHistoryDays,
	freeMaxGroups, freeMaxBubbles, plusMaxBubbles, circleMaxMembers *int,
) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if freeHistoryDays != nil && *freeHistoryDays >= 1 && *freeHistoryDays <= 365 {
		s.cfg.FreeHistoryDays = *freeHistoryDays
	}
	if freeFriendHistoryDays != nil && *freeFriendHistoryDays >= 1 && *freeFriendHistoryDays <= 365 {
		s.cfg.FreeFriendHistoryDays = *freeFriendHistoryDays
	}
	if plusHistoryDays != nil && *plusHistoryDays >= 1 && *plusHistoryDays <= 365 {
		s.cfg.PlusHistoryDays = *plusHistoryDays
	}
	if s.cfg.PlusHistoryDays < s.cfg.FreeHistoryDays {
		s.cfg.PlusHistoryDays = s.cfg.FreeHistoryDays
	}
	if proHistoryDays != nil && *proHistoryDays >= 1 && *proHistoryDays <= 365 {
		s.cfg.ProHistoryDays = *proHistoryDays
	}
	if s.cfg.ProHistoryDays < s.cfg.PlusHistoryDays {
		s.cfg.ProHistoryDays = s.cfg.PlusHistoryDays
	}
	if freeMaxGroups != nil && *freeMaxGroups >= 1 && *freeMaxGroups <= 100 {
		s.cfg.FreeMaxGroups = *freeMaxGroups
	}
	if freeMaxBubbles != nil && *freeMaxBubbles >= 1 && *freeMaxBubbles <= 100 {
		s.cfg.FreeMaxBubbles = *freeMaxBubbles
	}
	if plusMaxBubbles != nil && *plusMaxBubbles >= 1 && *plusMaxBubbles <= 100 {
		s.cfg.PlusMaxBubbles = *plusMaxBubbles
	}
	if s.cfg.PlusMaxBubbles < s.cfg.FreeMaxBubbles {
		s.cfg.PlusMaxBubbles = s.cfg.FreeMaxBubbles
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
	s.UpdateAllLimits(
		parseOpt("free_history_days"),
		parseOpt("free_friend_history_days"),
		parseOpt("plus_history_days"),
		parseOpt("pro_history_days"),
		parseOpt("free_max_groups"),
		parseOpt("free_max_bubbles"),
		parseOpt("plus_max_bubbles"),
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

// ProductTier maps StoreKit / Google Play product identifiers to a Sanka subscription tier.
// - Sanka Plus (Individual, 1 user): sanka.plus.* (and legacy sanka.pro.* individual SKUs)
// - Sanka Pro  (Family, 1 circle up to 10 members): sanka.circle.*, sanka.family.*, sanka.pro.family.*
func ProductTier(productID string) (string, bool) {
	id := strings.ToLower(strings.TrimSpace(productID))
	switch {
	case strings.Contains(id, "circle") || strings.Contains(id, "group") || strings.Contains(id, "family"):
		return TierProCircle, true
	case strings.Contains(id, "plus") || strings.Contains(id, "pro"):
		return TierProIndividual, true
	default:
		return "", false
	}
}

func (s *Service) entitlementsForTier(tier string) *Entitlements {
	cfg := s.Settings()
	switch tier {
	case TierUnlimited:
		return &Entitlements{
			BillingEnabled:    false,
			Tier:              TierUnlimited,
			TierDisplayName:   "Unlimited",
			IsPro:             true,
			IsPlus:            true,
			IsFamilyPro:       true,
			HistoryDays:       cfg.ProHistoryDays,
			FriendHistoryDays: cfg.ProHistoryDays,
			MaxGroups:         0,
			MaxBubbles:        0,
			CircleMaxMembers:  cfg.CircleMaxMembers,
			CanReplayOwn:      true,
			CanReplayFriends:  true,
			ReplayDays:        30,
			CanBatteryAlerts:  true,
			CanDrivingReports: true,
			CanPrioritySOS:    true,
			CanCustomIcons:    true,
		}
	case TierProCircle, TierCircleMember:
		label := "Sanka Pro"
		if tier == TierCircleMember {
			label = "Sanka Pro (Family)"
		}
		return &Entitlements{
			BillingEnabled:    true,
			Tier:              tier,
			TierDisplayName:   label,
			IsPro:             true,
			IsPlus:            true,
			IsFamilyPro:       true,
			HistoryDays:       cfg.ProHistoryDays,
			FriendHistoryDays: cfg.ProHistoryDays,
			MaxGroups:         0,
			MaxBubbles:        0,
			CircleMaxMembers:  cfg.CircleMaxMembers,
			CanReplayOwn:      true,
			CanReplayFriends:  true,
			ReplayDays:        30,
			CanBatteryAlerts:  true,
			CanDrivingReports: true,
			CanPrioritySOS:    true,
			CanCustomIcons:    true,
		}
	case TierProIndividual:
		return &Entitlements{
			BillingEnabled:    true,
			Tier:              TierProIndividual,
			TierDisplayName:   "Sanka Plus",
			IsPro:             true,
			IsPlus:            true,
			IsFamilyPro:       false,
			HistoryDays:       cfg.PlusHistoryDays,
			FriendHistoryDays: cfg.PlusHistoryDays,
			MaxGroups:         0,
			MaxBubbles:        cfg.PlusMaxBubbles,
			CircleMaxMembers:  cfg.CircleMaxMembers,
			CanReplayOwn:      true,
			CanReplayFriends:  true,
			ReplayDays:        30,
			CanBatteryAlerts:  true,
			CanDrivingReports: false,
			CanPrioritySOS:    true,
			CanCustomIcons:    true,
		}
	default:
		return &Entitlements{
			BillingEnabled:    true,
			Tier:              TierFree,
			TierDisplayName:   "Free",
			IsPro:             false,
			IsPlus:            false,
			IsFamilyPro:       false,
			HistoryDays:       cfg.FreeHistoryDays,
			FriendHistoryDays: cfg.FreeFriendHistoryDays,
			MaxGroups:         cfg.FreeMaxGroups,
			MaxBubbles:        cfg.FreeMaxBubbles,
			CircleMaxMembers:  cfg.CircleMaxMembers,
			CanReplayOwn:      true,
			CanReplayFriends:  false,
			ReplayDays:        cfg.FreeHistoryDays,
			CanBatteryAlerts:  false,
			CanDrivingReports: false,
			CanPrioritySOS:    false,
			CanCustomIcons:    false,
		}
	}
}

func (s *Service) GetEntitlements(ctx context.Context, userID uuid.UUID) (*Entitlements, error) {
	cfg := s.Settings()
	if !cfg.Enabled {
		return s.entitlementsForTier(TierUnlimited), nil
	}

	// 1. Check user's own active subscription first (prefer Sanka Pro family over Sanka Plus individual).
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
		// If the user has Plus individually AND belongs to a Pro-boosted family circle,
		// elevate them to Sanka Pro benefits while preserving their own subscription metadata.
		if subTier == TierProIndividual {
			var boostedGroupID uuid.UUID
			var circleExpires *time.Time
			if cErr := s.pool.QueryRow(ctx, `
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
			`, userID, cfg.CircleMaxMembers).Scan(&boostedGroupID, &circleExpires); cErr == nil {
				ent := s.entitlementsForTier(TierCircleMember)
				ent.ProductID = productID
				ent.Status = status
				ent.AutoRenew = autoRenew
				ent.ExpiresAt = expiresAt
				if ent.ExpiresAt == nil {
					ent.ExpiresAt = circleExpires
				}
				ent.CircleGroupID = &boostedGroupID
				return ent, nil
			}
		}
		ent := s.entitlementsForTier(subTier)
		ent.ProductID = productID
		ent.Status = status
		ent.AutoRenew = autoRenew
		ent.ExpiresAt = expiresAt
		ent.CircleGroupID = circleGroupID
		return ent, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}

	// 2. Check if any group the user belongs to is boosted by an active Sanka Pro family plan.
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
	`, userID, cfg.CircleMaxMembers).Scan(&boostedGroupID, &circleExpires)
	if err == nil {
		ent := s.entitlementsForTier(TierCircleMember)
		ent.Status = "active"
		ent.ExpiresAt = circleExpires
		ent.CircleGroupID = &boostedGroupID
		return ent, nil
	}
	if !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}

	// 3. Free tier.
	return s.entitlementsForTier(TierFree), nil
}

func (s *Service) CanCreateGroup(ctx context.Context, userID uuid.UUID) error {
	return s.CanJoinGroup(ctx, userID, nil)
}

// CanJoinGroup checks if userID may create or join another group. Joining a group that is already
// covered by a Sanka Pro family subscription with available slots is always allowed.
func (s *Service) CanJoinGroup(ctx context.Context, userID uuid.UUID, targetGroupID *uuid.UUID) error {
	cfg := s.Settings()
	if !cfg.Enabled {
		return nil
	}
	ent, err := s.GetEntitlements(ctx, userID)
	if err != nil {
		return err
	}
	if ent.MaxGroups <= 0 {
		return nil
	}
	if targetGroupID != nil && *targetGroupID != uuid.Nil {
		var alreadyMember bool
		if err := s.pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2)`, *targetGroupID, userID).Scan(&alreadyMember); err == nil && alreadyMember {
			return nil
		}
		var boostedSlotsAvailable bool
		if err := s.pool.QueryRow(ctx, `
			SELECT EXISTS(
				SELECT 1 FROM subscriptions s
				WHERE s.tier = 'pro_circle'
				  AND s.circle_group_id = $1
				  AND s.status IN ('active', 'grace_period')
				  AND (s.expires_at IS NULL OR s.expires_at > NOW())
				  AND (SELECT COUNT(*) FROM group_members gm WHERE gm.group_id = $1) < $2
			)
		`, *targetGroupID, cfg.CircleMaxMembers).Scan(&boostedSlotsAvailable); err == nil && boostedSlotsAvailable {
			return nil
		}
	}
	var count int
	if err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM group_members WHERE user_id = $1`, userID).Scan(&count); err != nil {
		return err
	}
	if count >= ent.MaxGroups {
		if ent.MaxGroups == 1 {
			return fmt.Errorf("%w: Free plan includes 1 private group. Upgrade to Sanka Plus or Pro for unlimited groups", ErrUpgradeRequired)
		}
		return fmt.Errorf("%w: Free plan includes up to %d private groups", ErrUpgradeRequired, ent.MaxGroups)
	}
	return nil
}

func (s *Service) CanCreateBubble(ctx context.Context, userID uuid.UUID) error {
	if !s.Enabled() {
		return nil
	}
	ent, err := s.GetEntitlements(ctx, userID)
	if err != nil {
		return err
	}
	if ent.MaxBubbles <= 0 {
		return nil
	}
	var count int
	if err := s.pool.QueryRow(ctx, `SELECT COUNT(*) FROM bubbles WHERE owner_user_id = $1`, userID).Scan(&count); err != nil {
		return err
	}
	if count >= ent.MaxBubbles {
		if ent.Tier == TierProIndividual {
			return fmt.Errorf("%w: Sanka Plus includes up to %d Place Alerts. Upgrade to Sanka Pro for unlimited Place Alerts", ErrUpgradeRequired, ent.MaxBubbles)
		}
		if ent.MaxBubbles == 1 {
			return fmt.Errorf("%w: Free plan includes 1 Place Alert. Upgrade to Sanka Plus or Pro for more", ErrUpgradeRequired)
		}
		return fmt.Errorf("%w: Free plan includes up to %d Place Alerts", ErrUpgradeRequired, ent.MaxBubbles)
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

// ActiveProUserIDs returns every user currently entitled to extended retention (Plus or Pro).
func (s *Service) ActiveProUserIDs(ctx context.Context) ([]uuid.UUID, error) {
	proIDs, plusIDs, err := s.RetentionUserBuckets(ctx)
	if err != nil {
		return nil, err
	}
	seen := make(map[uuid.UUID]struct{}, len(proIDs)+len(plusIDs))
	out := make([]uuid.UUID, 0, len(proIDs)+len(plusIDs))
	for _, id := range proIDs {
		seen[id] = struct{}{}
		out = append(out, id)
	}
	for _, id := range plusIDs {
		if _, ok := seen[id]; !ok {
			seen[id] = struct{}{}
			out = append(out, id)
		}
	}
	return out, nil
}

// RetentionUserBuckets separates users into 90-day Sanka Pro retention (proIDs) and 30-day
// Sanka Plus retention (plusIDs). Plus retention also preserves location points of groupmates
// sharing a circle with an active Sanka Plus or Sanka Pro subscriber so paid viewers never see
// truncated friend history caused by Free-tier pruning.
func (s *Service) RetentionUserBuckets(ctx context.Context) (proIDs []uuid.UUID, plusIDs []uuid.UUID, err error) {
	cfg := s.Settings()
	proRows, err := s.pool.Query(ctx, `
		SELECT DISTINCT u_id FROM (
			SELECT user_id AS u_id
			FROM subscriptions
			WHERE tier = 'pro_circle'
			  AND status IN ('active', 'grace_period')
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
			UNION
			SELECT gm_peer.user_id AS u_id
			FROM subscriptions s
			JOIN group_members gm_sub ON gm_sub.user_id = s.user_id
			JOIN group_members gm_peer ON gm_peer.group_id = gm_sub.group_id
			WHERE s.tier = 'pro_circle'
			  AND s.status IN ('active', 'grace_period')
			  AND (s.expires_at IS NULL OR s.expires_at > NOW())
		) active_pro
	`, cfg.CircleMaxMembers)
	if err != nil {
		return nil, nil, err
	}
	for proRows.Next() {
		var id uuid.UUID
		if err := proRows.Scan(&id); err != nil {
			proRows.Close()
			return nil, nil, err
		}
		proIDs = append(proIDs, id)
	}
	if err := proRows.Err(); err != nil {
		proRows.Close()
		return nil, nil, err
	}
	proRows.Close()

	plusRows, err := s.pool.Query(ctx, `
		SELECT DISTINCT u_id FROM (
			SELECT user_id AS u_id
			FROM subscriptions
			WHERE tier = 'pro_individual'
			  AND status IN ('active', 'grace_period')
			  AND (expires_at IS NULL OR expires_at > NOW())
			UNION
			SELECT gm_peer.user_id AS u_id
			FROM subscriptions s
			JOIN group_members gm_sub ON gm_sub.user_id = s.user_id
			JOIN group_members gm_peer ON gm_peer.group_id = gm_sub.group_id
			WHERE s.tier = 'pro_individual'
			  AND s.status IN ('active', 'grace_period')
			  AND (s.expires_at IS NULL OR s.expires_at > NOW())
		) active_plus
	`)
	if err != nil {
		return nil, nil, err
	}
	for plusRows.Next() {
		var id uuid.UUID
		if err := plusRows.Scan(&id); err != nil {
			plusRows.Close()
			return nil, nil, err
		}
		plusIDs = append(plusIDs, id)
	}
	if err := plusRows.Err(); err != nil {
		plusRows.Close()
		return nil, nil, err
	}
	plusRows.Close()
	return proIDs, plusIDs, nil
}
