package com.if1997.result;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link ResultPersistenceListener}가 DB 쓰기를 넘기는 전용 스레드 풀. 게임 루프(4)의 타이머 스레드
 * 풀(서버 전체 방이 나눠 쓰는 4개)과 분리해서, 10a의 DB 왕복이 다른 방의 타이머를 막지 않게 한다.
 *
 * <p>destroyMethod를 {@code shutdown}이 아니라 {@code close}로 둔다 — {@code shutdown()}만 부르고
 * 끝내면(스레드가 데몬이라 서버 프로세스를 안 막더라도) 배포·재시작 타이밍에 막 끝난 게임의 저장 작업이
 * 큐에 있거나 실행 중이던 채로 그냥 버려질 수 있다(리뷰에서 지적됨). JDK의 {@code ExecutorService.close()}
 * (21+)는 shutdown 후 끝날 때까지 기다리고, 인터럽트되면 그때 가서 shutdownNow로 넘어간다 — Spring이
 * 컨텍스트를 내릴 때 이 빈을 닫으면서 자동으로 그 순서를 따른다.
 */
@Configuration
class ResultPersistenceExecutorConfig {

	private static final int THREADS = 2;
	private static final AtomicInteger COUNTER = new AtomicInteger();

	@Bean(destroyMethod = "close")
	ExecutorService resultSaveExecutor() {
		ThreadFactory factory = runnable -> {
			Thread thread = new Thread(runnable, "result-save-" + COUNTER.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
		return Executors.newFixedThreadPool(THREADS, factory);
	}
}
