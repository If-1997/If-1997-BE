package com.if1997.domain.ranking.dto.response;

import com.if1997.domain.ranking.service.RankedSeat;

/** 게임 중 공개하는 한 자리의 순위. 다른 사람의 보유 주식과 현금은 넣지 않고 자산 총액만 보낸다. */
public record RankingEntry(int seat, String nickname, long asset, int rank) {

	public static RankingEntry from(RankedSeat seat) {
		return new RankingEntry(seat.seat(), seat.nickname(), seat.asset(), seat.rank());
	}
}
