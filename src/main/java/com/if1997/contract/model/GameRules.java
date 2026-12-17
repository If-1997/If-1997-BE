package com.if1997.contract.model;

/** 계좌 개설과 결과 집계가 같은 원금을 사용한다. */
public final class GameRules {
	public static final long STARTING_CASH = 50_000_000L;

	private GameRules() {
	}

	public static final int TURNS = 10;
	public static final int WEEKS_PER_TURN = 52;
}
