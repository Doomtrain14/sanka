package chat

import (
	"math"
	"strings"
	"testing"
)

func TestNormalizeLocation(t *testing.T) {
	loc, err := normalizeLocation(&SharedLocation{
		Latitude:  14.5995,
		Longitude: 120.9842,
		Label:     "  Coffee\nShop  ",
	})
	if err != nil || loc == nil || loc.Label != "Coffee Shop" {
		t.Fatalf("expected cleaned location, got loc=%+v err=%v", loc, err)
	}
	longLabel := strings.Repeat("a", MaxLocationLabelRunes+25)
	trimmed, err := normalizeLocation(&SharedLocation{Latitude: 0, Longitude: 0, Label: longLabel})
	if err != nil || len([]rune(trimmed.Label)) != MaxLocationLabelRunes {
		t.Fatalf("expected label truncated to %d runes, got %d (err=%v)", MaxLocationLabelRunes, len([]rune(trimmed.Label)), err)
	}
	for _, bad := range []*SharedLocation{
		{Latitude: 91, Longitude: 0},
		{Latitude: -91, Longitude: 0},
		{Latitude: 0, Longitude: 181},
		{Latitude: 0, Longitude: -181},
		{Latitude: math.NaN(), Longitude: 0},
		{Latitude: 0, Longitude: math.Inf(1)},
	} {
		if _, err := normalizeLocation(bad); err != ErrLocation {
			t.Fatalf("expected ErrLocation for %+v, got %v", bad, err)
		}
	}
}
