package billing

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"math/big"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func buildTestJWS(t *testing.T, payload any) (jws string, rootFingerprint string) {
	t.Helper()
	rootKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	leafKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}

	rootTmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "Test Root CA", Organization: []string{"Test Org"}},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	rootDER, err := x509.CreateCertificate(rand.Reader, rootTmpl, rootTmpl, &rootKey.PublicKey, rootKey)
	if err != nil {
		t.Fatal(err)
	}
	rootCert, err := x509.ParseCertificate(rootDER)
	if err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(rootDER)

	leafTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2),
		Subject:      pkix.Name{CommonName: "StoreKit Leaf"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageAny},
	}
	leafDER, err := x509.CreateCertificate(rand.Reader, leafTmpl, rootCert, &leafKey.PublicKey, rootKey)
	if err != nil {
		t.Fatal(err)
	}

	hdrBytes, _ := json.Marshal(appleJWSHeader{
		Alg: "ES256",
		X5C: []string{
			base64.StdEncoding.EncodeToString(leafDER),
			base64.StdEncoding.EncodeToString(rootDER),
		},
	})
	payBytes, _ := json.Marshal(payload)
	signingInput := base64.RawURLEncoding.EncodeToString(hdrBytes) + "." + base64.RawURLEncoding.EncodeToString(payBytes)

	digest := sha256.Sum256([]byte(signingInput))
	r, s, err := ecdsa.Sign(rand.Reader, leafKey, digest[:])
	if err != nil {
		t.Fatal(err)
	}
	sig := make([]byte, 64)
	r.FillBytes(sig[:32])
	s.FillBytes(sig[32:])

	return signingInput + "." + base64.RawURLEncoding.EncodeToString(sig), hex.EncodeToString(sum[:])
}

func TestVerifyAppleJWSPinnedRoot(t *testing.T) {
	tx := AppleTransactionPayload{
		TransactionID:         "10001",
		OriginalTransactionID: "10001",
		BundleID:              "com.sanka.app",
		ProductID:             "sanka.circle.monthly",
		ExpiresDate:           time.Now().Add(24 * time.Hour).UnixMilli(),
		Environment:           "Sandbox",
	}

	valid, rootFP := buildTestJWS(t, tx)
	var decoded AppleTransactionPayload

	// Self-signed test root must be rejected by production Apple Root CA pinning.
	if err := VerifyAppleJWS(valid, &decoded); err == nil {
		t.Fatal("expected forged/non-Apple root cert to fail pinned verification")
	}

	// Valid signature with trusted pinned root succeeds.
	if err := verifyJWSWithPinnedRoots(valid, &decoded, map[string]bool{rootFP: true}); err != nil {
		t.Fatalf("expected valid JWS, got %v", err)
	}
	if decoded.OriginalTransactionID != "10001" || decoded.ProductID != "sanka.circle.monthly" {
		t.Fatalf("unexpected decoded payload: %+v", decoded)
	}

	// Tampered signature must fail even with pinned root.
	tampered := valid[:len(valid)-4] + "AAAA"
	if err := verifyJWSWithPinnedRoots(tampered, &decoded, map[string]bool{rootFP: true}); err == nil {
		t.Fatal("expected tampered JWS to fail")
	}
}

func TestProductTierAndStatus(t *testing.T) {
	cases := map[string]string{
		"sanka.plus.monthly":   TierProIndividual,
		"sanka.plus.yearly":    TierProIndividual,
		"sanka.pro.monthly":    TierProIndividual,
		"sanka.pro.yearly":     TierProIndividual,
		"sanka.circle.monthly": TierProCircle,
		"sanka.circle.yearly":  TierProCircle,
		"sanka.family.yearly":  TierProCircle,
	}
	for prod, want := range cases {
		got, ok := ProductTier(prod)
		if !ok || got != want {
			t.Fatalf("ProductTier(%q) = (%q, %v), want (%q, true)", prod, got, ok, want)
		}
	}
	if _, ok := ProductTier("unknown.sku"); ok {
		t.Fatal("expected unknown SKU to fail")
	}

	future := time.Now().Add(2 * time.Hour).UnixMilli()
	past := time.Now().Add(-2 * time.Hour).UnixMilli()
	if st, _ := deriveAppleStatus(&AppleTransactionPayload{ExpiresDate: future}, "DID_RENEW"); st != "active" {
		t.Fatalf("expected active, got %s", st)
	}
	if st, _ := deriveAppleStatus(&AppleTransactionPayload{ExpiresDate: future, RevocationDate: past}, ""); st != "revoked" {
		t.Fatalf("expected revoked, got %s", st)
	}
	if st, _ := deriveAppleStatus(&AppleTransactionPayload{ExpiresDate: past}, "EXPIRED"); st != "expired" {
		t.Fatalf("expected expired, got %s", st)
	}
}

func TestEntitlementMatrixForFreePlusAndPro(t *testing.T) {
	svc := NewService(nil, Config{Enabled: true})

	free := svc.entitlementsForTier(TierFree)
	if free.TierDisplayName != "Free" || free.IsPro || free.IsPlus || free.IsFamilyPro {
		t.Fatalf("unexpected free flags: %+v", free)
	}
	if free.MaxGroups != 1 || free.MaxBubbles != 1 || free.HistoryDays != 2 || free.FriendHistoryDays != 1 {
		t.Fatalf("unexpected free limits: %+v", free)
	}
	if !free.CanReplayOwn || free.CanReplayFriends || free.CanBatteryAlerts || free.CanDrivingReports || free.CanCustomIcons {
		t.Fatalf("unexpected free feature gates: %+v", free)
	}

	plus := svc.entitlementsForTier(TierProIndividual)
	if plus.TierDisplayName != "Sanka Plus" || !plus.IsPlus || plus.IsFamilyPro {
		t.Fatalf("unexpected plus flags: %+v", plus)
	}
	if plus.MaxGroups != 0 || plus.MaxBubbles != 5 || plus.HistoryDays != 30 || plus.FriendHistoryDays != 30 || plus.ReplayDays != 30 {
		t.Fatalf("unexpected plus limits: %+v", plus)
	}
	if !plus.CanReplayFriends || !plus.CanBatteryAlerts || plus.CanDrivingReports || !plus.CanCustomIcons {
		t.Fatalf("unexpected plus feature gates: %+v", plus)
	}

	pro := svc.entitlementsForTier(TierProCircle)
	if pro.TierDisplayName != "Sanka Pro" || !pro.IsFamilyPro || pro.CircleMaxMembers != 10 {
		t.Fatalf("unexpected pro flags: %+v", pro)
	}
	if pro.MaxGroups != 0 || pro.MaxBubbles != 0 || pro.HistoryDays != 90 || pro.FriendHistoryDays != 90 || pro.ReplayDays != 30 {
		t.Fatalf("unexpected pro limits: %+v", pro)
	}
	if !pro.CanDrivingReports || !pro.CanBatteryAlerts || !pro.CanPrioritySOS {
		t.Fatalf("unexpected pro feature gates: %+v", pro)
	}
}

func TestGooglePlayOAuthAndSubscriptionStatus(t *testing.T) {
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	pemBytes := pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(key)})
	saJSON, _ := json.Marshal(googleServiceAccount{
		ClientEmail: "sanka@test.iam.gserviceaccount.com",
		PrivateKey:  string(pemBytes),
	})

	now := time.Now().UTC()
	expFuture := now.Add(48 * time.Hour).Format(time.RFC3339)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/token":
			_, _ = w.Write([]byte(`{"access_token":"tok-123","expires_in":3600}`))
		case "/androidpublisher/v3/applications/com.sanka.app/purchases/subscriptionsv2/tokens/ptok-abc":
			if r.Header.Get("Authorization") != "Bearer tok-123" {
				w.WriteHeader(http.StatusUnauthorized)
				return
			}
			_, _ = w.Write([]byte(`{"subscriptionState":"SUBSCRIPTION_STATE_ACTIVE","lineItems":[{"productId":"sanka.circle.yearly","expiryTime":"` + expFuture + `","autoRenewingPlan":{"autoRenewEnabled":true}}]}`))
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer srv.Close()

	svc := NewService(nil, Config{
		Enabled:                      true,
		GooglePlayPackageName:        "com.sanka.app",
		GooglePlayServiceAccountJSON: string(saJSON),
		GooglePlayRTDNToken:          "secret-tok",
	})
	svc.gplayTokenURL = srv.URL + "/token"
	svc.gplayAPIBase = srv.URL

	if !svc.GoogleRTDNTokenValid("secret-tok") || svc.GoogleRTDNTokenValid("wrong") {
		t.Fatal("GoogleRTDNTokenValid mismatch")
	}

	sub, err := svc.fetchGoogleSubscriptionV2(context.Background(), "ptok-abc")
	if err != nil {
		t.Fatalf("fetchGoogleSubscriptionV2 err: %v", err)
	}
	st, pid, exp, autoRenew := deriveGoogleStatus(sub, now)
	if st != "active" || pid != "sanka.circle.yearly" || exp == nil || !autoRenew {
		t.Fatalf("deriveGoogleStatus = (%q, %q, %v, %v)", st, pid, exp, autoRenew)
	}
}
