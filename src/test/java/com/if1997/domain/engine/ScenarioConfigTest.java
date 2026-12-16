package com.if1997.domain.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Scenario;

class ScenarioConfigTest {

	private final ScenarioConfig config = new ScenarioConfig();

	/**
	 * 리뷰에서 "StockPriceEngine의 drift==0.0 분기는 도달 불가능한 데드 코드"라는 주장이
	 * 있었는데, 실제로는 거시 경로가 정확히 균형점을 지나는 조합이 있어 도달 가능함을 직접
	 * 계산해 확인했다 (IEEE-754 double 연산). 이슈 #81에서 BASELINE_GROWTH·trough·recoveryYear를
	 * 재조정하면서 그 조합도 바뀌었다 — 새 상수에서는 NORMAL 위기 + SLOW 회복 + 5년차 하나만
	 * progress=(5-1)/(6-1)=0.8이 되어 {@code -0.12 + 0.15*0.8 = 0.0}이 비트까지 정확히 성립한다
	 * (WEAK·STRONG은 어느 회복 시기에서도 정수 연차에서 0이 되지 않는다). 그 사실을 회귀
	 * 테스트로 고정해둔다.
	 */
	@Test
	void NORMAL_위기_SLOW_회복_5년차는_국가_경제가_정확히_0이다() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.SLOW, BoomSector.DOMESTIC);

		assertThat(config.marketGrowth(scenario, 5)).isEqualTo(0.0);
	}

	@Test
	void 회복_시기_이후엔_기준_성장률을_그대로_돌려준다() {
		Scenario fast = new Scenario(CrisisSeverity.STRONG, RecoverySpeed.FAST, BoomSector.DOMESTIC);
		Scenario slow = new Scenario(CrisisSeverity.WEAK, RecoverySpeed.SLOW, BoomSector.DOMESTIC);

		assertThat(config.marketGrowth(fast, 4)).isEqualTo(0.03);
		assertThat(config.marketGrowth(fast, 10)).isEqualTo(0.03);
		assertThat(config.marketGrowth(slow, 6)).isEqualTo(0.03);
	}

	@Test
	void 뜨는_업종_보너스는_해가_지날수록_커진다() {
		Scenario scenario = new Scenario(CrisisSeverity.NORMAL, RecoverySpeed.FAST, BoomSector.DOMESTIC);

		assertThat(config.boomBonus(scenario, 1)).isCloseTo(0.015, offset(1e-12));
		assertThat(config.boomBonus(scenario, 10)).isCloseTo(0.06, offset(1e-12));
	}

	@Test
	void 환율_변화는_국가_경제_성장률에_계수_1을_곱한_반대_부호다() {
		Scenario scenario = new Scenario(CrisisSeverity.STRONG, RecoverySpeed.FAST, BoomSector.DOMESTIC);

		double marketGrowth = config.marketGrowth(scenario, 1);
		assertThat(config.fxChange(scenario, 1)).isEqualTo(-marketGrowth);
	}
}
