package main

import (
	"fmt"
	"math/rand"
	"time"
)

const maxFingers = 5

func StartPlayer(id int, verbose bool) PlayerRef {
	inbox := make(chan MatchInvite)
	crownCh := make(chan chan struct{})
	go playerLoop(id, inbox, crownCh, verbose)
	return PlayerRef{
		ID:      id,
		Inbox:   inbox,
		CrownCh: crownCh,
	}
}

func playerLoop(
	id int,
	inbox <-chan MatchInvite,
	crownCh <-chan chan struct{},
	verbose bool,
) {
	rng := rand.New(rand.NewSource(time.Now().UnixNano() + int64(id)*7919))
	for {
		select {
		case invite := <-inbox:
			myMove := rng.Intn(maxFingers + 1)
			invite.MoveCh <- myMove
			result := <-invite.ResultCh
			if !result.Won {
				if verbose {
					fmt.Printf("Player %d Eliminated in Round %d (Match %d) by Player %d (sum=%d)\n",
						id, invite.Round, invite.MatchID, result.OpponentID, result.Sum)
				}
				return
			}
		case ackCh := <-crownCh:
			if verbose {
				fmt.Printf("\nPlayer %d CROWNED TOURNAMENT CHAMPION!\n", id)
			}
			ackCh <- struct{}{}
			return
		}
	}
}