package com.if1997.domain.game.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.core.annotation.AnnotationAwareOrderComparator;

import com.if1997.contract.game.PhaseListener;

final class PhaseListenerSorter {
	private PhaseListenerSorter() {}

	/** @Order 값이 작은 것부터 정렬한 복사본. */
	static List<PhaseListener> sorted(List<PhaseListener> listeners) {
		List<PhaseListener> sorted = new ArrayList<>(listeners);
		AnnotationAwareOrderComparator.sort(sorted);
		return List.copyOf(sorted);
	}
}
