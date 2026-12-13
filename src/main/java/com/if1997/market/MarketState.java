package com.if1997.market;

import java.util.List;

import com.if1997.contract.model.GameScript;

/**
 * 방 하나의 시장 상태. seatNumbers는 onGameStart 시점 좌석 스냅샷(리스트 인덱스 → 실제 좌석 번호,
 * GameScript.rumors()의 자리 순서와 맞춰 쓴다). revealedTurn/revealedWeek는 onPlaybackTick에서만
 * 바꾸고, 그 호출은 항상 방 락 안에서 일어난다.
 */
class MarketState {

	private final long seed;
	private final GameScript script;
	private final List<Integer> seatNumbers;
	private volatile int revealedTurn;
	private volatile int revealedWeek;

	MarketState(long seed, GameScript script, List<Integer> seatNumbers) {
		this.seed = seed;
		this.script = script;
		this.seatNumbers = List.copyOf(seatNumbers);
	}

	long seed() {
		return seed;
	}

	GameScript script() {
		return script;
	}

	List<Integer> seatNumbers() {
		return seatNumbers;
	}

	void markRevealed(int turn, int week) {
		this.revealedTurn = turn;
		this.revealedWeek = week;
	}

	boolean isRevealed(int turn, int week) {
		return turn < revealedTurn || (turn == revealedTurn && week <= revealedWeek);
	}
}
