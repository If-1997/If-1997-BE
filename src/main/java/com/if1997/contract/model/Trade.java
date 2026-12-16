package com.if1997.contract.model;

import java.time.Instant;

/**
 * 게임 중 메모리에 쌓는 거래 기록 (PRD trades 표).
 * week는 긴급 매도일 때만 값이 있고, 아니면 null이다. price는 1주 가격이다.
 * createdAt은 실제로 체결된 시각이다(trades.created_at과 1:1 대응) — 10a가 버그 추적·밸런스 분석에 쓴다.
 */
public record Trade(
		int seat,
		int turn,
		Integer week,
		String companyCode,
		Side side,
		int quantity,
		long price,
		long fee,
		boolean emergency,
		Instant createdAt) {
}
