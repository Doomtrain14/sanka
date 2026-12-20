package privacy

import (
	"context"
	"fmt"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// Service is the single centralized authorization gate for all location,
// path history, bubble-trigger, and device telemetry reads.
//
// Invariant: user.role ('admin') is NEVER consulted or given bypass access.
// Even an Admin can see another user's telemetry ONLY when that user is
// actively sharing inside a mutual private group.
type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service {
	return &Service{pool: pool}
}

// CanViewUserTelemetry returns true iff viewerID is allowed to see subjectID's
// live location, path history, or device telemetry. If groupID is non-nil,
// visibility is checked strictly within that private group.
func (s *Service) CanViewUserTelemetry(ctx context.Context, viewerID, subjectID uuid.UUID, groupID *uuid.UUID) (bool, error) {
	if viewerID == subjectID {
		if groupID == nil {
			return true, nil
		}
		var inGroup bool
		err := s.pool.QueryRow(ctx, `
			SELECT EXISTS(
				SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2
			)
		`, *groupID, viewerID).Scan(&inGroup)
		return inGroup, err
	}

	if groupID != nil {
		return sharedInGroup(ctx, s.pool, viewerID, subjectID, *groupID, "")
	}

	var allowed bool
	err := s.pool.QueryRow(ctx, `
		SELECT EXISTS(
			SELECT 1
			FROM users subj
			JOIN group_members gm_subj ON gm_subj.user_id = subj.id
			JOIN group_members gm_view ON gm_view.group_id = gm_subj.group_id AND gm_view.user_id = $1
			WHERE subj.id = $2
			  AND subj.is_active = TRUE
			  AND subj.global_sharing_enabled = TRUE
			  AND (subj.sharing_paused_until IS NULL OR subj.sharing_paused_until <= NOW())
			  AND gm_subj.sharing_enabled = TRUE
		)
	`, viewerID, subjectID).Scan(&allowed)
	if err != nil {
		return false, fmt.Errorf("check mutual telemetry visibility: %w", err)
	}
	return allowed, nil
}

// SharingSubjectsSQL lists subjects sharing with viewer $1 in group $2. Use the
// same predicate for individual authorization and atomic group reservations.
const SharingSubjectsSQL = `
	SELECT subj.id
	FROM users subj
	JOIN group_members gm_subj ON gm_subj.user_id = subj.id AND gm_subj.group_id = $2
	JOIN group_members gm_view ON gm_view.user_id = $1 AND gm_view.group_id = $2
	JOIN users viewer ON viewer.id = gm_view.user_id AND viewer.is_active
	WHERE subj.is_active AND subj.global_sharing_enabled
	  AND (subj.sharing_paused_until IS NULL OR subj.sharing_paused_until <= NOW())
	  AND gm_subj.sharing_enabled`

// LockSharing holds the same consent and membership rows through a requested live write.
func LockSharing(ctx context.Context, tx pgx.Tx, viewerID, subjectID, groupID uuid.UUID) (bool, error) {
	return sharedInGroup(ctx, tx, viewerID, subjectID, groupID, " FOR SHARE")
}

func sharedInGroup(ctx context.Context, db interface {
	QueryRow(context.Context, string, ...any) pgx.Row
}, viewerID, subjectID, groupID uuid.UUID, lock string) (bool, error) {
	var allowed bool
	err := db.QueryRow(ctx, `SELECT EXISTS (`+SharingSubjectsSQL+` AND subj.id = $3`+lock+`)`,
		viewerID, groupID, subjectID).Scan(&allowed)
	if err != nil {
		return false, fmt.Errorf("check group telemetry visibility: %w", err)
	}
	return allowed, nil
}

// IsGroupMember returns true iff userID is an active member of groupID.
func (s *Service) IsGroupMember(ctx context.Context, userID, groupID uuid.UUID) (bool, error) {
	var ok bool
	err := s.pool.QueryRow(ctx, `
		SELECT EXISTS(SELECT 1 FROM group_members WHERE group_id = $1 AND user_id = $2)
	`, groupID, userID).Scan(&ok)
	return ok, err
}

// EligibleViewersForSubject returns every viewer userID allowed to receive
// live updates from subjectID, mapped to the mutual group IDs where subjectID
// currently shares location. Includes subjectID itself mapped to its groups.
func (s *Service) EligibleViewersForSubject(ctx context.Context, subjectID uuid.UUID) (map[uuid.UUID][]uuid.UUID, error) {
	result := make(map[uuid.UUID][]uuid.UUID)

	// Always include the subject's own devices for multi-device sync
	ownRows, err := s.pool.Query(ctx, `SELECT group_id FROM group_members WHERE user_id = $1`, subjectID)
	if err != nil {
		return nil, fmt.Errorf("query own groups: %w", err)
	}
	for ownRows.Next() {
		var gid uuid.UUID
		if err := ownRows.Scan(&gid); err != nil {
			ownRows.Close()
			return nil, err
		}
		result[subjectID] = append(result[subjectID], gid)
	}
	ownRows.Close()

	rows, err := s.pool.Query(ctx, `
		SELECT gm_view.user_id, gm_subj.group_id
		FROM users subj
		JOIN group_members gm_subj ON gm_subj.user_id = subj.id
		JOIN group_members gm_view ON gm_view.group_id = gm_subj.group_id
		JOIN users viewer ON viewer.id = gm_view.user_id
		WHERE subj.id = $1
		  AND subj.is_active = TRUE
		  AND subj.global_sharing_enabled = TRUE
		  AND (subj.sharing_paused_until IS NULL OR subj.sharing_paused_until <= NOW())
		  AND gm_subj.sharing_enabled = TRUE
		  AND viewer.is_active = TRUE
		  AND gm_view.user_id <> $1
	`, subjectID)
	if err != nil {
		return nil, fmt.Errorf("query eligible viewers: %w", err)
	}
	defer rows.Close()

	for rows.Next() {
		var viewerID, groupID uuid.UUID
		if err := rows.Scan(&viewerID, &groupID); err != nil {
			return nil, err
		}
		result[viewerID] = append(result[viewerID], groupID)
	}
	return result, rows.Err()
}
