package main

import (
	"flag"
	"fmt"
	"os"
	"time"
)

func main() {
	m := flag.Int("m", 3, "Number of rounds (total players N = 2^m)")
	verbose := flag.Bool("verbose", true, "Print detailed round and match logs")
	flag.Parse()

	if *m < 0 || *m > maxTournamentRounds {
		fmt.Fprintf(os.Stderr, "Error: -m must be between 0 and %d (got %d)\n", maxTournamentRounds, *m)
		os.Exit(1)
	}

	start := time.Now()
	winnerID, err := RunTournament(*m, *verbose)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Tournament error: %v\n", err)
		os.Exit(1)
	}

	elapsed := time.Since(start)
	fmt.Printf("\nTournament finished in %v | Winner: Player %d (out of %d players)\n",
		elapsed.Round(time.Microsecond), winnerID, 1<<*m)
}