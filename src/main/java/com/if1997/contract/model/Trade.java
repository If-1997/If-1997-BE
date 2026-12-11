package com.if1997.contract.model;

/**
 * 게임 중 메모리에 쌓는 거래 기록 (PRD trades 표).
 * week는 긴급 매도일 때만 값이 있고, 아니면 null이다. price는 1주 가격이다.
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
		boolean emergency) {
}
