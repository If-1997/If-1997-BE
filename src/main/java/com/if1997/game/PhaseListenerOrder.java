package com.if1997.game;

import java.util.ArrayList;
import java.util.List;

import org.springframework.core.annotation.AnnotationAwareOrderComparator;

import com.if1997.contract.PhaseListener;

/**
 * PhaseListener 구현이 붙일 @Order 값 (F4-4). 게임 루프는 작은 값부터 6 → 8 → 9 → 10a 순서로 부른다.
 * 시장(6)이 먼저 그 단계의 가격과 뉴스를 열고, 주문(8)이 그 가격으로 받고, 순위(9)가 그 결과로 계산하고,
 * 결과 저장(10a)이 마지막에 남긴다. @Order가 없는 구현은 맨 뒤로 간다.
 */
public final class PhaseListenerOrder {

	public static final int MARKET = 600;
	public static final int LEDGER = 800;
	public static final int RANKING = 900;
	public static final int RESULT_STORE = 1000;

	private PhaseListenerOrder() {
	}

	/** @Order 값이 작은 것부터 정렬한 복사본. */
	static List<PhaseListener> sorted(List<PhaseListener> listeners) {
		List<PhaseListener> sorted = new ArrayList<>(listeners);
		AnnotationAwareOrderComparator.sort(sorted);
		return List.copyOf(sorted);
	}
}
