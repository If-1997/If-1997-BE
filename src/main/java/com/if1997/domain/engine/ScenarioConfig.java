package com.if1997.domain.engine;

import org.springframework.stereotype.Component;

import com.if1997.contract.engine.ScenarioProvider;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Scenario;

/**
 * 시나리오별 연도 거시 경로 (PRD ScenarioConfig: m_y, f_y, s_{k,y}).
 * 위기 세기에 따른 바닥값에서 회복 시기에 맞춰 선형으로 회복한다.
 * 밸런스를 맞추기 전 placeholder 수치이며, 팀이 플레이테스트로 조정한다 (PRD "콘텐츠와 일정").
 * 이슈 #81(밸런스 패치)에서 뉴스·소문 강화와 짝을 맞춰 한 번 재조정했다.
 */
@Component
public class ScenarioConfig implements ScenarioProvider {

	private static final double BASELINE_GROWTH = 0.03;

	/**
	 * 달러 값 변화 계수. 회복기(m_y = BASELINE_GROWTH &gt; 0, 빚 드래그 = 0)엔 수출비중 x_c 회사의
	 * 순효과가 {@code m_y * (1 - x_c * FX_CHANGE_COEFFICIENT)}인데, 이게 음수가 되려면
	 * {@code FX_CHANGE_COEFFICIENT > 1 / x_c}가 필요하다. 전체 회사 중 x_c 최댓값이 0.8
	 * (NEULBOM·BYEOLBIT)이라 임계값은 BASELINE_GROWTH 값과 무관하게 정확히 {@code 1/0.8 = 1.25}다.
	 * 지금 값(1.0)은 이보다 작아, 회복기엔 수출 회사도 항상 순효과가 양수로 유지된다.
	 */
	private static final double FX_CHANGE_COEFFICIENT = 1.0;
	private static final double BOOM_BONUS_BASE = 0.01;
	private static final double BOOM_BONUS_PER_YEAR = 0.005;

	/** 국가 경제 m_y. */
	public double marketGrowth(Scenario scenario, int year) {
		double trough = trough(scenario.crisis());
		int recoveryYear = recoveryYear(scenario.recovery());
		if (year >= recoveryYear) {
			return BASELINE_GROWTH;
		}
		double progress = (double) (year - 1) / (recoveryYear - 1);
		return trough + (BASELINE_GROWTH - trough) * progress;
	}

	/** 달러 값 변화 f_y. 경제가 나쁠수록 달러가 오른다. */
	public double fxChange(Scenario scenario, int year) {
		return -marketGrowth(scenario, year) * FX_CHANGE_COEFFICIENT;
	}

	/** 뜨는 업종 보너스 s_y. 해가 지날수록 커진다. */
	public double boomBonus(Scenario scenario, int year) {
		return BOOM_BONUS_BASE + BOOM_BONUS_PER_YEAR * year;
	}

	private double trough(CrisisSeverity crisis) {
		return switch (crisis) {
			case WEAK -> -0.05;
			case NORMAL -> -0.12;
			case STRONG -> -0.18;
		};
	}

	private int recoveryYear(RecoverySpeed recovery) {
		return recovery == RecoverySpeed.FAST ? 4 : 6;
	}
}
