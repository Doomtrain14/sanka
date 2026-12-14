package bubbles

import (
	"testing"
	"time"
)

func TestEvaluateTransitionHysteresisAndCooldown(t *testing.T) {
	t0 := time.Now().UTC()

	// 1. Initial fix outside sets baseline without emitting a spurious alert
	inside, ev := EvaluateTransition(false, false, 300, 100, 10, t0, nil, 120)
	if inside || ev != "" {
		t.Fatalf("expected baseline outside with no alert, got inside=%v ev=%q", inside, ev)
	}

	// 2. Move inside radius -> emits "enter"
	t1 := t0.Add(30 * time.Second)
	inside, ev = EvaluateTransition(true, false, 80, 100, 10, t1, nil, 120)
	if !inside || ev != "enter" {
		t.Fatalf("expected enter transition, got inside=%v ev=%q", inside, ev)
	}

	// 3. Edge jitter just outside radius (110m < 100 + 15m hysteresis buffer) -> stays inside, no exit spam
	t2 := t1.Add(150 * time.Second)
	inside, ev = EvaluateTransition(true, true, 110, 100, 10, t2, &t1, 120)
	if !inside || ev != "" {
		t.Fatalf("expected hysteresis buffer to suppress edge jitter, got inside=%v ev=%q", inside, ev)
	}

	// 4. Far outside (160m) but still within cooldown (20s < 120s) -> suppressed
	t3 := t1.Add(20 * time.Second)
	inside, ev = EvaluateTransition(true, true, 160, 100, 10, t3, &t1, 120)
	if !inside || ev != "" {
		t.Fatalf("expected cooldown to suppress exit, got inside=%v ev=%q", inside, ev)
	}

	// 5. Far outside after cooldown elapsed -> emits "exit"
	t4 := t1.Add(180 * time.Second)
	inside, ev = EvaluateTransition(true, true, 160, 100, 10, t4, &t1, 120)
	if inside || ev != "exit" {
		t.Fatalf("expected exit transition after cooldown and buffer, got inside=%v ev=%q", inside, ev)
	}
}
