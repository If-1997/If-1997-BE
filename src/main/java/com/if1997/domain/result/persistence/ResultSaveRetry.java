package com.if1997.domain.result.persistence;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;

import io.micrometer.core.instrument.MeterRegistry;

/** 준비된 한 판의 쓰기만 재시도한다. 방 상태를 다시 읽지 않는다. */
record ResultSaveRetry(GameRecordWriter writer, MeterRegistry registry) {
	private static final Logger log = LoggerFactory.getLogger(ResultSaveRetry.class);
	static final int MAX_SAVE_ATTEMPTS = 3;
	private static final Duration RETRY_BACKOFF = Duration.ofMillis(50);

	void saveWithRetry(Runnable save, String roomId, String gameId, boolean aborted) {
		for (int attempt = 1; attempt <= MAX_SAVE_ATTEMPTS; attempt++) {
			try {
				save.run();
				return;
			} catch (RuntimeException e) {
				boolean retryable = isRetryable(e);
				if (!retryable || attempt == MAX_SAVE_ATTEMPTS) {
					if (isActuallyAlreadySaved(gameId)) {
						log.warn("게임 결과 저장 실패로 보였지만 실제로는 이미 저장돼 있었다(거짓 경보): "
								+ "roomId={}, gameId={}, aborted={}", roomId, gameId, aborted, e);
						return;
					}
					registry.counter("game.result.save.failed",
							"reason", retryable ? "retry_exhausted" : "non_retryable").increment();
					log.error("게임 결과 저장 실패({}) — 이 판의 기록은 남지 않는다: roomId={}, gameId={}, aborted={}",
							retryable ? attempt + "번 재시도 모두 실패" : "재시도 대상이 아닌 오류", roomId,
							gameId, aborted, e);
					return;
				}
				log.warn("게임 결과 저장 실패, {}번째 재시도 예정: roomId={}, gameId={}, aborted={}", attempt + 1,
						roomId, gameId, aborted, e);
				sleep(RETRY_BACKOFF);
			}
		}
	}

	private boolean isRetryable(RuntimeException e) {
		return !(e instanceof DataIntegrityViolationException);
	}

	/**
	 * 실패로 단정하기 전에 확인하는 호출(alreadySaved)도 같은 DB 장애로 똑같이 실패할 수 있다 — 여기서
	 * 예외가 새어나가면 saveWithRetry를 부른 saveExecutor 작업 전체가 조용히 끝나 버려서, 원래 남겨야 할
	 * "이 판의 기록은 남지 않는다" ERROR 로그조차 사라진다(리뷰에서 지적됨). 그래서 확인 자체가 실패하면
	 * "저장 안 된 것으로 간주"하고 원래 ERROR 로그로 넘어가게, 예외를 여기서 끊는다.
	 */
	private boolean isActuallyAlreadySaved(String gameId) {
		try {
			return writer.alreadySaved(gameId);
		} catch (RuntimeException e) {
			log.warn("저장 성공 여부 확인(alreadySaved)도 실패했다 — 저장 안 된 것으로 간주한다: gameId={}", gameId, e);
			return false;
		}
	}

	private void sleep(Duration duration) {
		try {
			Thread.sleep(duration.toMillis());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
