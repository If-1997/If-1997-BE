package com.if1997.domain.result.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Trade;

/** 실제로 저장하지 않고 호출을 기록만 한다. {@link ResultPersistenceListener}의 분기 로직만 확인할 때 쓴다. */
class RecordingGameRecordWriter implements GameRecordWriter {

	private final List<Finished> finishedCalls = new ArrayList<>();
	private final List<Aborted> abortedCalls = new ArrayList<>();

	List<Finished> finishedCalls() {
		return List.copyOf(finishedCalls);
	}

	List<Aborted> abortedCalls() {
		return List.copyOf(abortedCalls);
	}

	@Override
	public void saveFinished(GameResult result, long seed, List<Trade> trades, Instant startedAt,
			Instant finishedAt) {
		finishedCalls.add(new Finished(result, seed, List.copyOf(trades), startedAt, finishedAt));
	}

	@Override
	public void saveAbortedMulti(String gameId, GameMode mode, Instant startedAt, Instant finishedAt) {
		abortedCalls.add(new Aborted(gameId, mode, startedAt, finishedAt));
	}

	@Override
	public boolean alreadySaved(String gameId) {
		return finishedCalls.stream().anyMatch(call -> call.result().gameId().equals(gameId))
				|| abortedCalls.stream().anyMatch(call -> call.gameId().equals(gameId));
	}

	record Finished(GameResult result, long seed, List<Trade> trades, Instant startedAt, Instant finishedAt) {
	}

	record Aborted(String gameId, GameMode mode, Instant startedAt, Instant finishedAt) {
	}
}
