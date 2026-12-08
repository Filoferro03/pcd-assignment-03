package main

import (
	"fmt"
	"runtime"
	"testing"
	"time"
)

func TestInvalidM(t *testing.T) {
	if _, err := RunTournament(-1, false); err == nil {
		t.Fatalf("expected error for negative m, got nil")
	}
}

func TestTournamentSizes(t *testing.T) {
	cases := []int{0, 1, 2, 3, 5, 8}
	for _, m := range cases {
		t.Run(fmt.Sprintf("m=%d_players=%d", m, 1<<m), func(t *testing.T) {
			numPlayers := 1 << m
			winner, err := RunTournament(m, false)
			if err != nil {
				t.Fatalf("unexpected error for m=%d: %v", m, err)
			}
			if winner < 1 || winner > numPlayers {
				t.Fatalf("winner ID %d out of valid range [1..%d]", winner, numPlayers)
			}
		})
	}
}

func TestNoGoroutineLeak(t *testing.T) {
	runtime.GC()
	time.Sleep(20 * time.Millisecond)
	baseline := runtime.NumGoroutine()
	winner, err := RunTournament(6, false)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if winner < 1 || winner > 64 {
		t.Fatalf("invalid winner ID: %d", winner)
	}
	deadline := time.Now().Add(500 * time.Millisecond)
	for time.Now().Before(deadline) {
		if runtime.NumGoroutine() <= baseline {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Fatalf("goroutine leak detected: baseline=%d, after tournament=%d",
		baseline, runtime.NumGoroutine())
}

func TestConcurrentTournamentsIsolation(t *testing.T) {
	const parallelRuns = 10
	const m = 4
	done := make(chan error)
	for i := 0; i < parallelRuns; i++ {
		go func() {
			winner, err := RunTournament(m, false)
			if err != nil {
				done <- err
				return
			}
			if winner < 1 || winner > (1<<m) {
				done <- fmt.Errorf("winner %d out of range", winner)
				return
			}
			done <- nil
		}()
	}
	for i := 0; i < parallelRuns; i++ {
		if err := <-done; err != nil {
			t.Fatalf("concurrent tournament failed: %v", err)
		}
	}
}