package com.if1997.domain.ranking.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.if1997.contract.model.Outcome;

/** 순위와 최종 결과 판정 (F9-1, F9-2). 금액은 모두 원 단위 long이다. */
final class RankingCalculator {

	/** 이 금액 이상이면 생존 (기획 의도 6장). 게임 규칙이라 설정값으로 빼지 않는다. */
	static final long SURVIVED_MIN_ASSET = 10_000_000L;
	/** 이 금액 이상이면 겨우 버팀, 미만이면 파산. */
	static final long BARELY_MIN_ASSET = 3_000_000L;

	private RankingCalculator() {
	}

	/**
	 * 자산이 많은 순서로 밀집 순위를 매긴다: 자산이 같으면 같은 순위이고, 다음 순위는 건너뛰지 않는다 (1, 1, 2).
	 * 같은 순위 안에서는 자리 번호가 작은 쪽을 앞에 둔다.
	 */
	static List<RankedSeat> rank(List<SeatAsset> seats) {
		List<SeatAsset> sorted = new ArrayList<>(seats);
		sorted.sort(Comparator.comparingLong(SeatAsset::asset).reversed().thenComparingInt(SeatAsset::seat));

		List<RankedSeat> ranked = new ArrayList<>(sorted.size());
		int rank = 0;
		Long previousAsset = null;
		for (SeatAsset seat : sorted) {
			if (previousAsset == null || seat.asset() != previousAsset) {
				rank++;
				previousAsset = seat.asset();
			}
			ranked.add(new RankedSeat(seat.seat(), seat.nickname(), seat.cash(), seat.asset(), rank));
		}
		return List.copyOf(ranked);
	}

	/** 1,000만 원 이상 생존, 300만 원 이상 겨우 버팀, 300만 원 미만 파산. 경계값은 위쪽 결과에 속한다. */
	static Outcome outcomeOf(long asset) {
		if (asset >= SURVIVED_MIN_ASSET) {
			return Outcome.SURVIVED;
		}
		if (asset >= BARELY_MIN_ASSET) {
			return Outcome.BARELY;
		}
		return Outcome.BANKRUPT;
	}
}
