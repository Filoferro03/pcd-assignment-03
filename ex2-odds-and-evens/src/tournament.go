package main

import "fmt"

const maxTournamentRounds = 14

func RunTournament(m int, verbose bool) (int, error) {
	if m < 0 || m > maxTournamentRounds {
		return 0, fmt.Errorf("m must be between 0 and %d, got %d", maxTournamentRounds, m)
	}

	numPlayers := 1 << m // 2^m
	if verbose {
		fmt.Printf("=== Starting Odds-and-Evens Tournament: m=%d (%d players, %d rounds) ===\n",
			m, numPlayers, m)
	}

	currentLevel := make([]<-chan PlayerRef, numPlayers)
	for i := 0; i < numPlayers; i++ {
		player := StartPlayer(i+1, verbose)
		leafCh := make(chan PlayerRef)
		go func(p PlayerRef, out chan<- PlayerRef) {
			out <- p
		}(player, leafCh)
		currentLevel[i] = leafCh
	}

	for round := 1; round <= m; round++ {
		numMatches := len(currentLevel) / 2
		nextLevel := make([]<-chan PlayerRef, numMatches)
		for matchIdx := 0; matchIdx < numMatches; matchIdx++ {
			outCh := make(chan PlayerRef)
			go RunMatch(
				round,
				matchIdx+1,
				currentLevel[2*matchIdx],
				currentLevel[2*matchIdx+1],
				outCh,
				verbose,
			)
			nextLevel[matchIdx] = outCh
		}
		currentLevel = nextLevel
	}

	champion := <-currentLevel[0]
	ackCh := make(chan struct{})
	champion.CrownCh <- ackCh
	<-ackCh

	return champion.ID, nil
}