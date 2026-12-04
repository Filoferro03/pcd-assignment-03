package main

type Parity int

const (
	Even Parity = iota
	Odd
)

func (p Parity) String() string {
	if p == Even {
		return "EVEN"
	}
	return "ODD"
}

type MatchInvite struct {
	Round          int
	MatchID        int
	AssignedParity Parity
	MoveCh         chan<- int
	ResultCh       <-chan MatchResult
}

type MatchResult struct {
	Won          bool
	OpponentID   int
	OpponentMove int
	Sum          int
}

type PlayerRef struct {
	ID      int
	Inbox   chan<- MatchInvite
	CrownCh chan<- chan struct{}
}