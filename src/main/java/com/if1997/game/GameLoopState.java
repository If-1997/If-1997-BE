package com.if1997.game;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.if1997.contract.model.Phase;

/**
 * 한 판의 턴과 단계 (PRD "게임 중 메모리 상태"의 GameLoopState).
 * 방 락 안에서만 읽고 바꾼다. 락을 잡는 것은 GameLoopService의 몫이다.
 */
class GameLoopState {

	private final String gameId;
	private int turn;
	private Phase phase;
	/** 단계에 들어갈 때마다 1씩 오른다. 예약할 때의 값과 다르면 그 타이머는 지나간 단계의 것이다. */
	private long phaseVersion;
	private Instant phaseStartedAt;
	/** 혼자 하기의 사고팔기는 시간 제한이 없어 null이다. */
	private Instant phaseEndsAt;
	private final TreeSet<Integer> readySeats = new TreeSet<>();
	/** 반영한 준비 완료 요청. "자리:requestId" 모양이라 다른 사람의 요청 ID와 겹치지 않는다. */
	private final Set<String> processedReadyRequestIds = new HashSet<>();
	private GameTimer.Scheduled scheduledTask;
	private boolean finished;

	GameLoopState(String gameId) {
		this.gameId = gameId;
	}

	/** 새 단계에 들어간다. 걸려 있던 예약을 취소하고 준비 완료를 비운다. 올린 phaseVersion을 돌려준다. */
	long enter(int turn, Phase phase, Instant startedAt, Instant endsAt) {
		cancelScheduled();
		this.turn = turn;
		this.phase = phase;
		this.phaseStartedAt = startedAt;
		this.phaseEndsAt = endsAt;
		this.readySeats.clear();
		return ++phaseVersion;
	}

	void schedule(GameTimer.Scheduled task) {
		cancelScheduled();
		this.scheduledTask = task;
	}

	void cancelScheduled() {
		if (scheduledTask != null) {
			scheduledTask.cancel();
			scheduledTask = null;
		}
	}

	void finish() {
		cancelScheduled();
		finished = true;
	}

	/** 바뀌었으면 true. */
	boolean setReady(int seat, boolean ready) {
		return ready ? readySeats.add(seat) : readySeats.remove(seat);
	}

	/** 이 자리의 이 요청을 처음 반영하는 것이면 true를 돌려주고 반영했다고 남긴다. */
	boolean markReadyRequestProcessed(int seat, String requestId) {
		return processedReadyRequestIds.add(seat + ":" + requestId);
	}

	boolean isReadyRequestProcessed(int seat, String requestId) {
		return processedReadyRequestIds.contains(seat + ":" + requestId);
	}

	/** 접속 중인 자리가 하나 이상 있고, 그 자리가 모두 준비 완료를 눌렀는지 (PRD "끊겼을 때" 2). */
	boolean allConnectedReady(Set<Integer> connectedSeats) {
		return !connectedSeats.isEmpty() && readySeats.containsAll(connectedSeats);
	}

	String gameId() {
		return gameId;
	}

	int turn() {
		return turn;
	}

	Phase phase() {
		return phase;
	}

	long phaseVersion() {
		return phaseVersion;
	}

	Instant phaseStartedAt() {
		return phaseStartedAt;
	}

	Instant phaseEndsAt() {
		return phaseEndsAt;
	}

	List<Integer> readySeats() {
		return List.copyOf(readySeats);
	}

	boolean finished() {
		return finished;
	}
}
