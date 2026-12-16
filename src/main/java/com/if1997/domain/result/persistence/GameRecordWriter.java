package com.if1997.domain.result.persistence;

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

	/**
	 * 이 gameId로 games 행이 이미 있는지. 재시도가 "사실은 성공했던 저장"을 실패로 잘못 보고하지 않으려고
	 * 쓴다 — 1차 시도가 실제로는 커밋됐는데 커밋 확인 응답만 타임아웃났다면, 재시도는 같은 INSERT를 다시
	 * 시도하다가 제약 위반(TransientDataAccessException이 아님)으로 바로 포기해 버린다. 포기하기 전에
	 * 이걸로 "정말 안 남았는지" 한 번 더 확인한다.
	 */
	boolean alreadySaved(String gameId);
}
