package com.if1997.domain.ranking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Portfolio;

class AssetCalculatorTest {

	@Test
	void 주식이_없으면_자산은_현금이다() {
		Portfolio portfolio = new Portfolio(10_000_000L, Map.of(), 3);

		assertThat(AssetCalculator.assetOf(portfolio, code -> 99_999L)).isEqualTo(10_000_000L);
	}

	@Test
	void 자산은_현금에_보유_주식_수와_가격의_곱을_모두_더한_값이다() {
		Portfolio portfolio = new Portfolio(1_000L, Map.of("TAESAN", 3, "DAON", 10), 3);
		Map<String, Long> prices = Map.of("TAESAN", 41_200L, "DAON", 5_000L);

		assertThat(AssetCalculator.assetOf(portfolio, prices::get))
				.isEqualTo(1_000L + 3 * 41_200L + 10 * 5_000L);
	}

	@Test
	void 부도로_0원인_종목은_자산에_더해지지_않는다() {
		Portfolio portfolio = new Portfolio(500L, Map.of("TAESAN", 1_000), 3);

		assertThat(AssetCalculator.assetOf(portfolio, code -> 0L)).isEqualTo(500L);
	}

	@Test
	void long_범위를_넘으면_틀린_값_대신_예외를_던진다() {
		Portfolio portfolio = new Portfolio(Long.MAX_VALUE, Map.of("TAESAN", 1), 3);

		assertThatThrownBy(() -> AssetCalculator.assetOf(portfolio, code -> 1L))
				.isInstanceOf(ArithmeticException.class);
	}
}
