package com.if1997.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.if1997.contract.model.Candle;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.RumorEvent;

/**
 * 생성된 {@link GameScript}가 PRD 검증 규칙 4개를 지키는지 확인한다 (F5-3).
 * {@link StockPriceEngine}이 위반이 있으면 seed+1로 다시 만든다. 변동폭 상한·하한(S10)은
 * 검증 규칙이 아니라 {@code StockPriceEngine}의 캔들 생성 단계에서, 부도가 아닌 주에 대해서는
 * 애초에 어길 수 없게 강제하므로 여기 없다 (부도로 확정되는 주의 종가 0원은 이 캡과 무관한
 * 별도 예외다 — 사실상 -100%짜리 주간 변동이라 캡의 보장 범위 밖이다).
 *
 * 수치(MIN_RECOVERY_RATIO 등)는 플레이테스트 전 placeholder다. Python으로 현재 공식을
 * 재현해 18가지 시나리오 전부를 시뮬레이션한 결과를 근거로 골랐다 (PR 설명 참고).
 */
class ScenarioValidator {

	/** "10년 뒤 시장 평균이 1997년 바닥보다 충분히 올라있어야" (PRD, G9) — 최종/바닥 비율 최소치. */
	private static final double MIN_RECOVERY_RATIO = 1.1;
	private static final int MAX_DEFAULTS_PER_GAME = 1;
	private static final long MIN_NON_DEFAULT_PRICE = 1L;

	List<String> validate(GameScript script) {
		List<String> violations = new ArrayList<>();
		checkRecovery(script, violations);
		checkDefaultCount(script, violations);
		checkRumorDirectionConsistency(script, violations);
		checkNonDefaultFloor(script, violations);
		return violations;
	}

	/** 모든 회사가 같은 주차 수(520)를 갖는다고 가정한다 — {@link StockPriceEngine}이 항상 그렇게 만든다. */
	private void checkRecovery(GameScript script, List<String> violations) {
		if (script.candles().isEmpty()) {
			return; // 회사가 없으면 검사할 대상이 없음 — 방어적 가드(StockPriceEngine은 항상 6개 회사를 채움)
		}
		int totalWeeks = script.candles().values().iterator().next().size();
		int companyCount = script.candles().size();
		double bottom = Double.MAX_VALUE;
		double finalAverage = 0.0;

		for (int weekIndex = 0; weekIndex < totalWeeks; weekIndex++) {
			long sum = 0;
			for (List<Candle> candles : script.candles().values()) {
				sum += candles.get(weekIndex).close();
			}
			double average = (double) sum / companyCount;
			bottom = Math.min(bottom, average);
			if (weekIndex == totalWeeks - 1) {
				finalAverage = average;
			}
		}

		if (bottom <= 0 || finalAverage / bottom < MIN_RECOVERY_RATIO) {
			violations.add("10년 뒤 시장 평균(%.0f)이 바닥(%.0f) 대비 %.2f배로 충분히 회복하지 못함 (최소 %.2f배 필요)"
					.formatted(finalAverage, bottom, bottom > 0 ? finalAverage / bottom : 0.0, MIN_RECOVERY_RATIO));
		}
	}

	private void checkDefaultCount(GameScript script, List<String> violations) {
		if (script.defaults().size() > MAX_DEFAULTS_PER_GAME) {
			violations.add("부도 회사가 %d개로 최대 %d개를 넘음: %s"
					.formatted(script.defaults().size(), MAX_DEFAULTS_PER_GAME, script.defaults().keySet()));
		}
	}

	/** 같은 해 같은 회사에 대한 "진짜" 소문은 한 방향만이어야 한다. 가짜 소문은 가격에 영향이 없어 대상이 아니다. */
	private void checkRumorDirectionConsistency(GameScript script, List<String> violations) {
		for (Map.Entry<Integer, List<RumorEvent>> entry : script.rumors().entrySet()) {
			Map<String, Direction> genuineDirectionByCompany = new HashMap<>();
			for (RumorEvent rumor : entry.getValue()) {
				if (!rumor.genuine()) {
					continue;
				}
				Direction existing = genuineDirectionByCompany.putIfAbsent(rumor.companyCode(), rumor.direction());
				if (existing != null && existing != rumor.direction()) {
					violations.add("%d턴 %s 회사에 방향이 다른 진짜 소문이 동시에 있음 (%s, %s)"
							.formatted(entry.getKey(), rumor.companyCode(), existing, rumor.direction()));
				}
			}
		}
	}

	/**
	 * 부도 "이후" 주(종가 0원)는 정상이라 면제하지만, 부도 "이전" 주는 부도난 회사도 예외 없이
	 * 검사한다 — 회사 전체를 통째로 면제하면 부도 시점보다 앞선 주에 생기는 버그(예: 캔들 생성
	 * 로직의 off-by-one)를 이 검증이 못 잡는다 (리뷰에서 지적됨).
	 */
	private void checkNonDefaultFloor(GameScript script, List<String> violations) {
		for (Map.Entry<String, List<Candle>> entry : script.candles().entrySet()) {
			String companyCode = entry.getKey();
			Integer defaultWeek = script.defaults().get(companyCode);
			for (Candle candle : entry.getValue()) {
				if (defaultWeek != null && candle.week() >= defaultWeek) {
					continue;
				}
				if (candle.close() < MIN_NON_DEFAULT_PRICE) {
					violations.add("%s 회사의 %d주차(부도 전) 종가가 %d원으로 최소값(%d원) 미만"
							.formatted(companyCode, candle.week(), candle.close(), MIN_NON_DEFAULT_PRICE));
					break;
				}
			}
		}
	}
}
