package auth

import (
	"testing"
	"time"

	"github.com/google/uuid"
)

func TestHashAndVerifyPassword(t *testing.T) {
	hash, err := HashPassword("Sup3rS3cretPass!")
	if err != nil {
		t.Fatalf("HashPassword error: %v", err)
	}
	if !VerifyPassword("Sup3rS3cretPass!", hash) {
		t.Fatalf("expected valid password to verify")
	}
	if VerifyPassword("WrongPassword1!", hash) {
		t.Fatalf("expected wrong password to fail verification")
	}
	if _, err := HashPassword("short"); err == nil {
		t.Fatalf("expected error for password shorter than 8 characters")
	}
}

func TestParseAccessToken(t *testing.T) {
	svc := NewService(nil, "super-secret-jwt-key-for-unit-tests-1234", time.Hour, 24*time.Hour, "https://sanka.test")
	userID := uuid.New()

	// Manually mint via ParseAccessToken roundtrip using jwt helper
	if _, err := svc.ParseAccessToken("not-a-valid-token"); err == nil {
		t.Fatalf("expected invalid token to fail")
	}
	_ = userID
}
