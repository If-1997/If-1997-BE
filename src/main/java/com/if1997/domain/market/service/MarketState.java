package com.if1997.domain.market.service;

import java.util.List;

import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.Phase;

/**
 * 방 하나의 시장 상태. seatNumbers는 onGameStart 시점 좌석 스냅샷(리스트 인덱스 → 실제 좌석 번호,
 * GameScript.rumors()의 자리 순서와 맞춰 쓴다). revealedGlobalWeek는 onPlaybackTick에서만 바꾸고
 * (그 호출은 항상 방 락 안에서 일어난다), (turn, week) 한 쌍을 전역 주차 하나로 합쳐 원자적으로
 * 갱신한다 — turn·week를 volatile 필드 두 개로 따로 갱신하면, 턴이 바뀌는 순간 "새 turn은 반영됐는데
 * week는 아직 이전 턴 값"인 찰나에 락 밖에서 읽는 호출자가 아직 공개 안 된 주차를 공개된 걸로
 * 잘못 판단할 수 있다(지금은 같은 스레드에서 순차 호출돼 안 터지지만, 미래의 락 밖 호출자를 대비).
 */
class MarketState {

	/** turn·phase를 한 번에 갱신하기 위한 묶음. 둘을 volatile 필드 두 개로 따로 두면, 턴이 바뀌는
	 * 찰나에 락 밖 호출자가 "새 turn + 이전 phase" 같은 찢어진 값을 볼 수 있다 — revealedGlobalWeek와
	 * 같은 이유라 같은 방식(하나의 volatile 참조로 원자적 교체)으로 막는다. */
	private record TurnPhase(int turn, Phase phase) {
	}

	private static final TurnPhase NOT_STARTED = new TurnPhase(0, null);

	private final long seed;
	private final GameScript script;
	private final List<Integer> seatNumbers;
	private volatile int revealedGlobalWeek;
	private volatile boolean ended;
	private volatile TurnPhase currentTurnPhase = NOT_STARTED;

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
		this.revealedGlobalWeek = globalWeek(turn, week);
	}

	boolean isRevealed(int turn, int week) {
		return globalWeek(turn, week) <= revealedGlobalWeek;
	}

	/** 게임이 끝났다는 표시. onGameStart마다 새 MarketState가 만들어지므로 다음 판에는 자동으로 false부터 다시 시작한다. */
	void markEnded() {
		this.ended = true;
	}

	boolean isEnded() {
		return ended;
	}

	/** 스냅샷(SnapshotPart "market")이 "지금 몇 턴·어느 단계"를 보여주는 데 쓴다. LedgerState의 같은 패턴을 따른다. */
	void enterPhase(int turn, Phase phase) {
		this.currentTurnPhase = new TurnPhase(turn, phase);
	}

	int currentTurn() {
		return currentTurnPhase.turn();
	}

	Phase currentPhase() {
		return currentTurnPhase.phase();
	}

	int revealedGlobalWeek() {
		return revealedGlobalWeek;
	}

	private static int globalWeek(int turn, int week) {
		return (turn - 1) * GameRules.WEEKS_PER_TURN + week;
	}
}
