package billing

import (
	"context"
	"crypto/ecdsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"math/big"
	"strings"
	"time"

	"github.com/google/uuid"
)

// Official SHA-256 fingerprints of Apple's published Root CA certificates used for StoreKit 2
// and App Store Server Notifications V2 (https://www.apple.com/certificateauthority/).
var appleTrustedRootSHA256 = map[string]bool{
	"63343abfb89a6a03ebb57e9b3f5fa7be7c4f5c756f3017b3a8c488c3653e9179": true, // Apple Root CA - G3
	"c2b9b042dd57830e7d117dac55ac8ae19407d38e41d88f3215bc3a890444a050": true, // Apple Root CA - G2
}

type AppleTransactionPayload struct {
	TransactionID         string `json:"transactionId"`
	OriginalTransactionID string `json:"originalTransactionId"`
	BundleID              string `json:"bundleId"`
	ProductID             string `json:"productId"`
	PurchaseDate          int64  `json:"purchaseDate"`
	ExpiresDate           int64  `json:"expiresDate"`
	RevocationDate        int64  `json:"revocationDate"`
	Environment           string `json:"environment"`
	AppAccountToken       string `json:"appAccountToken"`
}

type appleJWSHeader struct {
	Alg string   `json:"alg"`
	X5C []string `json:"x5c"`
}

type appleNotificationPayload struct {
	NotificationType string `json:"notificationType"`
	Subtype          string `json:"subtype"`
	Data             struct {
		BundleID              string `json:"bundleId"`
		Environment           string `json:"environment"`
		SignedTransactionInfo string `json:"signedTransactionInfo"`
		SignedRenewalInfo     string `json:"signedRenewalInfo"`
	} `json:"data"`
}

type appleRenewalPayload struct {
	OriginalTransactionID string `json:"originalTransactionId"`
	AutoRenewStatus       int    `json:"autoRenewStatus"`
}

// VerifyAppleJWS verifies an ES256 JWS signed with an x5c certificate chain rooted in Apple's
// official Root CA certificates (G3/G2).
func VerifyAppleJWS(jws string, out any) error {
	return verifyJWSWithPinnedRoots(jws, out, appleTrustedRootSHA256)
}

func verifyJWSWithPinnedRoots(jws string, out any, trustedRootSHA256 map[string]bool) error {
	parts := strings.Split(strings.TrimSpace(jws), ".")
	if len(parts) != 3 {
		return fmt.Errorf("%w: malformed JWS", ErrInvalidReceipt)
	}

	hdrBytes, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return fmt.Errorf("%w: invalid header encoding", ErrInvalidReceipt)
	}
	var hdr appleJWSHeader
	if err := json.Unmarshal(hdrBytes, &hdr); err != nil {
		return fmt.Errorf("%w: invalid header json", ErrInvalidReceipt)
	}
	if hdr.Alg != "ES256" || len(hdr.X5C) == 0 {
		return fmt.Errorf("%w: unsupported JWS algorithm or missing x5c", ErrInvalidReceipt)
	}

	certs := make([]*x509.Certificate, 0, len(hdr.X5C))
	for _, b64 := range hdr.X5C {
		der, err := base64.StdEncoding.DecodeString(b64)
		if err != nil {
			return fmt.Errorf("%w: invalid x5c base64", ErrInvalidReceipt)
		}
		cert, err := x509.ParseCertificate(der)
		if err != nil {
			return fmt.Errorf("%w: invalid x5c certificate", ErrInvalidReceipt)
		}
		certs = append(certs, cert)
	}

	rootCert := certs[len(certs)-1]
	rootSum := sha256.Sum256(rootCert.Raw)
	rootHex := hex.EncodeToString(rootSum[:])
	if !trustedRootSHA256[rootHex] {
		return fmt.Errorf("%w: untrusted certificate chain root", ErrInvalidReceipt)
	}

	roots := x509.NewCertPool()
	roots.AddCert(rootCert)
	intermediates := x509.NewCertPool()
	for _, c := range certs[1 : len(certs)-1] {
		intermediates.AddCert(c)
	}
	if _, err := certs[0].Verify(x509.VerifyOptions{
		Roots:         roots,
		Intermediates: intermediates,
		KeyUsages:     []x509.ExtKeyUsage{x509.ExtKeyUsageAny},
	}); err != nil {
		return fmt.Errorf("%w: certificate chain verification failed", ErrInvalidReceipt)
	}

	pubKey, ok := certs[0].PublicKey.(*ecdsa.PublicKey)
	if !ok {
		return fmt.Errorf("%w: leaf key is not ECDSA", ErrInvalidReceipt)
	}

	sigBytes, err := base64.RawURLEncoding.DecodeString(parts[2])
	if err != nil || len(sigBytes) != 64 {
		return fmt.Errorf("%w: invalid ES256 signature length", ErrInvalidReceipt)
	}
	r := new(big.Int).SetBytes(sigBytes[:32])
	s := new(big.Int).SetBytes(sigBytes[32:])
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	if !ecdsa.Verify(pubKey, digest[:], r, s) {
		return fmt.Errorf("%w: JWS signature verification failed", ErrInvalidReceipt)
	}

	payloadBytes, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return fmt.Errorf("%w: invalid payload encoding", ErrInvalidReceipt)
	}
	if err := json.Unmarshal(payloadBytes, out); err != nil {
		return fmt.Errorf("%w: invalid payload json", ErrInvalidReceipt)
	}
	return nil
}

// VerifyAndRecordAppleTransaction verifies a StoreKit 2 JWS transaction from the iOS app
// and records or updates the user's subscription entitlement.
func (s *Service) VerifyAndRecordAppleTransaction(ctx context.Context, userID uuid.UUID, signedTransaction string) (*Entitlements, error) {
	if !s.cfg.Enabled {
		return nil, ErrBillingDisabled
	}
	var tx AppleTransactionPayload
	if err := VerifyAppleJWS(signedTransaction, &tx); err != nil {
		return nil, err
	}
	if err := s.validateAppleTransaction(&tx); err != nil {
		return nil, err
	}

	tier, ok := ProductTier(tx.ProductID)
	if !ok {
		return nil, fmt.Errorf("%w: unknown product %s", ErrInvalidReceipt, tx.ProductID)
	}

	status, expiresAt := deriveAppleStatus(&tx, "")
	env := tx.Environment
	if env == "" {
		env = "Production"
	}
	if err := s.UpsertSubscription(ctx, userID, "apple", tx.ProductID, tx.OriginalTransactionID, tier, status, env, expiresAt, status == "active"); err != nil {
		return nil, err
	}
	return s.GetEntitlements(ctx, userID)
}

// HandleAppleWebhook processes App Store Server Notifications V2 payloads.
func (s *Service) HandleAppleWebhook(ctx context.Context, signedPayload string) error {
	if !s.cfg.Enabled {
		return ErrBillingDisabled
	}
	var notif appleNotificationPayload
	if err := VerifyAppleJWS(signedPayload, &notif); err != nil {
		return err
	}
	if notif.Data.SignedTransactionInfo == "" {
		return nil
	}
	var tx AppleTransactionPayload
	if err := VerifyAppleJWS(notif.Data.SignedTransactionInfo, &tx); err != nil {
		return err
	}
	if err := s.validateAppleTransaction(&tx); err != nil {
		return err
	}

	tier, _ := ProductTier(tx.ProductID)
	status, expiresAt := deriveAppleStatus(&tx, notif.NotificationType)

	var autoRenew *bool
	if notif.Data.SignedRenewalInfo != "" {
		var renewal appleRenewalPayload
		if err := VerifyAppleJWS(notif.Data.SignedRenewalInfo, &renewal); err == nil {
			ar := renewal.AutoRenewStatus == 1
			autoRenew = &ar
		}
	}

	env := tx.Environment
	if env == "" {
		env = notif.Data.Environment
	}

	if err := s.UpdateByOriginalTransactionID(ctx, tx.OriginalTransactionID, tx.ProductID, tier, status, env, expiresAt, autoRenew); err != nil {
		return err
	}
	if tx.AppAccountToken != "" && tier != "" {
		if uid, err := uuid.Parse(tx.AppAccountToken); err == nil {
			ar := true
			if autoRenew != nil {
				ar = *autoRenew
			}
			_ = s.UpsertSubscription(ctx, uid, "apple", tx.ProductID, tx.OriginalTransactionID, tier, status, env, expiresAt, ar)
		}
	}
	return nil
}

func (s *Service) validateAppleTransaction(tx *AppleTransactionPayload) error {
	if tx.OriginalTransactionID == "" || tx.ProductID == "" {
		return fmt.Errorf("%w: missing transaction fields", ErrInvalidReceipt)
	}
	if s.cfg.AppleBundleID != "" && !strings.EqualFold(tx.BundleID, s.cfg.AppleBundleID) {
		return fmt.Errorf("%w: bundle id mismatch", ErrInvalidReceipt)
	}
	if !s.cfg.AllowSandbox && !strings.EqualFold(tx.Environment, "Production") {
		return errors.New("sandbox receipts are disabled in production")
	}
	return nil
}

func deriveAppleStatus(tx *AppleTransactionPayload, notificationType string) (string, *time.Time) {
	var expiresAt *time.Time
	if tx.ExpiresDate > 0 {
		t := time.UnixMilli(tx.ExpiresDate).UTC()
		expiresAt = &t
	}
	if tx.RevocationDate > 0 || notificationType == "REVOKE" || notificationType == "REFUND" {
		return "revoked", expiresAt
	}
	switch notificationType {
	case "EXPIRED", "GRACE_PERIOD_EXPIRED":
		return "expired", expiresAt
	case "DID_FAIL_TO_RENEW":
		if expiresAt != nil && expiresAt.After(time.Now().UTC()) {
			return "grace_period", expiresAt
		}
		return "expired", expiresAt
	}
	if expiresAt != nil && expiresAt.Before(time.Now().UTC()) {
		return "expired", expiresAt
	}
	return "active", expiresAt
}
