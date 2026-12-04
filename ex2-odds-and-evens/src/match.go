package main

import "fmt"

func RunMatch(
	round int,
	matchID int,
	leftCh <-chan PlayerRef,
	rightCh <-chan PlayerRef,
	outCh chan<- PlayerRef,
	verbose bool,
) {
	var p1, p2 PlayerRef
	for leftCh != nil || rightCh != nil {
		select {
		case p1 = <-leftCh:
			leftCh = nil
		case p2 = <-rightCh:
			rightCh = nil
		}
	}

	move1 := make(chan int)
	res1 := make(chan MatchResult)
	move2 := make(chan int)
	res2 := make(chan MatchResult)

	p1.Inbox <- MatchInvite{
		Round:          round,
		MatchID:        matchID,
		AssignedParity: Even,
		MoveCh:         move1,
		ResultCh:       res1,
	}
	p2.Inbox <- MatchInvite{
		Round:          round,
		MatchID:        matchID,
		AssignedParity: Odd,
		MoveCh:         move2,
		ResultCh:       res2,
	}

	var m1, m2 int
	var c1, c2 <-chan int = move1, move2
	for c1 != nil || c2 != nil {
		select {
		case m1 = <-c1:
			c1 = nil
		case m2 = <-c2:
			c2 = nil
		}
	}
	sum := m1 + m2
	p1Wins := (sum % 2) == 0
	var winner PlayerRef
	if p1Wins {
		winner = p1
	} else {
		winner = p2
	}
	if verbose {
		fmt.Printf("[Round %d | Match %d] Player %d (%s: %d) vs Player %d (%s: %d) -> sum=%d -> Winner: Player %d\n",
			round, matchID, p1.ID, Even, m1, p2.ID, Odd, m2, sum, winner.ID)
	}

	res1 <- MatchResult{Won: p1Wins, OpponentID: p2.ID, OpponentMove: m2, Sum: sum}
	res2 <- MatchResult{Won: !p1Wins, OpponentID: p1.ID, OpponentMove: m1, Sum: sum}

	outCh <- winner
}