package com.if1997.contract.model;

/**
 * 사건이 영향을 주는 대상 범위. MARKET이면 targetId는 null, COMPANY면 회사 코드,
 * SECTOR면 뜨는 업종(BoomSector) 이름이다 — 자세한 규칙은 {@link NewsEvent} 참고.
 */
public enum NewsTarget {
	MARKET, SECTOR, COMPANY
}
