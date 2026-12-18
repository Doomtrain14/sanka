package routing

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestParseOSRMReadsTheRouteOrSaysThereIsNone(t *testing.T) {
	eta, err := ParseOSRM([]byte(`{"code":"Ok","routes":[{"distance":5466.1,"duration":425.6}]}`))
	if err != nil || eta.DistanceM != 5466.1 || eta.DurationSec != 425.6 || eta.Source != "osrm" {
		t.Fatalf("eta = %+v, err = %v", eta, err)
	}
	if _, err := ParseOSRM([]byte(`{"code":"NoRoute","message":"Impossible route between points"}`)); !errors.Is(err, ErrNoRoute) {
		t.Fatalf("err = %v, want ErrNoRoute", err)
	}
}

func TestDriveAsksOnceForNearbyEnds(t *testing.T) {
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		if !strings.HasPrefix(r.URL.Path, "/route/v1/driving/121.023000,14.556000;121.053700,14.545400") {
			t.Errorf("path = %s (OSRM wants lng,lat)", r.URL.Path)
		}
		_, _ = w.Write([]byte(`{"code":"Ok","routes":[{"distance":5466,"duration":426}]}`))
	}))
	defer srv.Close()

	s := NewService(true, srv.URL+"/", "test")
	for _, lat := range []float64{14.556, 14.55601} {
		eta, err := s.Drive(context.Background(), lat, 121.023, 14.5454, 121.0537)
		if err != nil || eta.DurationSec != 426 {
			t.Fatalf("eta = %+v, err = %v", eta, err)
		}
	}
	if calls.Load() != 1 {
		t.Fatalf("router called %d times, want 1", calls.Load())
	}
	if NewService(false, srv.URL, "") != nil {
		t.Fatal("routing should be off when disabled")
	}
}
