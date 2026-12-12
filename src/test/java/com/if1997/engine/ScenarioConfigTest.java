package com.if1997.engine;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Scenario;

class ScenarioConfigTest {

	private final ScenarioConfig config = new ScenarioConfig();

	/**
	 * 리뷰에서 "StockPriceEngine의 drift==0.0 분기는 도달 불가능한 데드 코드"라는 주장이
	 * 있었는데, 실제로는 WEAK+SLOW 4년차에서 marketGrowth가 정확히 0.0이 되는 걸 직접
	 * 계산해 확인했다 (IEEE-754 double 연산). 그 사실을 회귀 테스트로 고정해둔다.
	 */
	@Test
	void WEAK_위기_SLOW_회복_4년차는_국가_경제가_정확히_0이다() {
		Scenario scenario = new Scenario(CrisisSeverity.WEAK, RecoverySpeed.SLOW, BoomSector.DOMESTIC);

		assertThat(config.marketGrowth(scenario, 4)).isEqualTo(0.0);
	}

	@Test
	void STRONG_위기_SLOW_회복_6년차도_국가_경제가_정확히_0이다() {
		Scenario scenario = new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.DOMESTIC);

		assertThat(config.marketGrowth(scenario, 6)).isEqualTo(0.0);
	}
}
