package com.if1997.engine;

import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Scenario;

/**
 * 시나리오별 연도 거시 경로 (PRD ScenarioConfig: m_y, f_y, s_{k,y}).
 * 위기 세기에 따른 바닥값에서 회복 시기에 맞춰 선형으로 회복한다.
 * 밸런스를 맞추기 전 placeholder 수치이며, 팀이 플레이테스트로 조정한다 (PRD "콘텐츠와 일정").
 */
public class ScenarioConfig {

	private static final double BASELINE_GROWTH = 0.05;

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
		return -marketGrowth(scenario, year) * 0.6;
	}

	/** 뜨는 업종 보너스 s_y. 해가 지날수록 커진다. */
	public double boomBonus(Scenario scenario, int year) {
		return 0.02 + 0.01 * year;
	}

	private double trough(CrisisSeverity crisis) {
		return switch (crisis) {
			case WEAK -> -0.05;
			case NORMAL -> -0.12;
			case STRONG -> -0.25;
		};
	}

	private int recoveryYear(RecoverySpeed recovery) {
		return recovery == RecoverySpeed.FAST ? 4 : 7;
	}
}
