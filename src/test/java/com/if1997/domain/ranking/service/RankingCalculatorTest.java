package com.if1997.domain.ranking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.if1997.contract.model.Outcome;

class RankingCalculatorTest {

	private static SeatAsset seat(int seat, long asset) {
		return new SeatAsset(seat, "손님" + seat, 0L, asset);
	}

	@Test
	void 자산이_많은_순서로_1위부터_매긴다() {
		List<RankedSeat> ranked = RankingCalculator.rank(List.of(seat(0, 100L), seat(1, 300L), seat(2, 200L)));

		assertThat(ranked).extracting(RankedSeat::seat, RankedSeat::rank)
				.containsExactly(tuple(1, 1), tuple(2, 2), tuple(0, 3));
	}

	@Test
	void 자산이_같으면_공동_순위이고_자리_번호_순서로_놓는다() {
		List<RankedSeat> ranked = RankingCalculator.rank(List.of(seat(1, 500L), seat(0, 500L)));

		assertThat(ranked).extracting(RankedSeat::seat, RankedSeat::rank)
				.containsExactly(tuple(0, 1), tuple(1, 1));
	}

	@Test
	void 공동_1위가_있어도_다음_순위를_건너뛰지_않는다() {
		List<RankedSeat> ranked = RankingCalculator.rank(List.of(seat(0, 500L), seat(1, 500L), seat(2, 100L)));

		assertThat(ranked).extracting(RankedSeat::rank).containsExactly(1, 1, 2);
	}

	@Test
	void 중간에_공동_순위가_있어도_밀집_순위로_매긴다() {
		List<RankedSeat> ranked = RankingCalculator.rank(
				List.of(seat(0, 900L), seat(1, 500L), seat(2, 500L), seat(3, 100L)));

		assertThat(ranked).extracting(RankedSeat::seat, RankedSeat::rank)
				.containsExactly(tuple(0, 1), tuple(1, 2), tuple(2, 2), tuple(3, 3));
	}

	@Test
	void 모두_자산이_같으면_모두_1위다() {
		List<RankedSeat> ranked = RankingCalculator.rank(List.of(seat(0, 0L), seat(1, 0L), seat(2, 0L)));

		assertThat(ranked).extracting(RankedSeat::rank).containsExactly(1, 1, 1);
	}

	@Test
	void 혼자_하기는_한_명이_1위다() {
		assertThat(RankingCalculator.rank(List.of(seat(0, 123L))))
				.extracting(RankedSeat::rank).containsExactly(1);
	}

	@Test
	void 자리가_없으면_빈_순위다() {
		assertThat(RankingCalculator.rank(List.of())).isEmpty();
	}

	@ParameterizedTest(name = "{0}원 → {1}")
	@CsvSource({
			"100000000, SURVIVED",
			"30000000, SURVIVED",
			"29999999, BARELY",
			"10000000, BARELY",
			"9999999, BANKRUPT",
			"0, BANKRUPT"
	})
	void 최종_자산으로_생존_겨우_버팀_파산을_정하고_경계값은_위쪽에_속한다(long asset, Outcome expected) {
		assertThat(RankingCalculator.outcomeOf(asset)).isEqualTo(expected);
	}
}
