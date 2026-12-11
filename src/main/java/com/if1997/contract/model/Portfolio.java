package com.if1997.contract.model;

import java.util.Map;

/**
 * 한 자리의 포트폴리오 (PRD "게임 중 메모리 상태").
 * cash는 원 단위, holdings는 회사 코드별 주식 수.
 */
public record Portfolio(long cash, Map<String, Integer> holdings, int emergencySellsLeft) {

	public Portfolio {
		holdings = Map.copyOf(holdings);
	}
}
