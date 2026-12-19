package billing

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"math/big"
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
		"sanka.pro.monthly":    TierProIndividual,
		"sanka.pro.yearly":     TierProIndividual,
		"sanka.circle.monthly": TierProCircle,
		"sanka.circle.yearly":  TierProCircle,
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
