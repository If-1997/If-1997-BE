package com.if1997.domain.ranking.service;

import java.util.List;

/** 한 턴이 끝난 뒤의 순위 (PRD 메모리 상태 Ranking). seats는 순위 순서, 같은 순위면 자리 번호 순서다. */
public record Ranking(int turn, List<RankedSeat> seats) {

	public Ranking {
		seats = List.copyOf(seats);
	}
}
