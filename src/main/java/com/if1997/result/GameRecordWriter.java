package com.if1997.result;

import java.time.Instant;
import java.util.List;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Trade;

/**
 * 끝난 게임 한 판을 DB에 남긴다 (F10a-1, F10a-2). {@link ResultPersistenceListener}가 종료 방식을
 * 가린 뒤 호출하고, 실제 저장(트랜잭션)은 {@link JpaGameRecordWriter}가 한다 — 같은 클래스 안에서
 * {@code @Transactional} 메서드를 호출하면 프록시를 안 거쳐 트랜잭션이 시작되지 않는 문제를 피하려고
 * 리스너와 분리했다.
 */
interface GameRecordWriter {

	/** 정상 종료. games·game_players·trades를 한 트랜잭션으로 남긴다. */
	void saveFinished(GameResult result, long seed, List<Trade> trades, Instant startedAt, Instant finishedAt);

	/** 중단(aborted) + MULTI. games만 ABORTED로 남긴다 — seed/시나리오는 이미 알 수 없어 null이다. */
	void saveAbortedMulti(String gameId, GameMode mode, Instant startedAt, Instant finishedAt);
}
