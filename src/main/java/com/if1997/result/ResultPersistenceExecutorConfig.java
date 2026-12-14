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
 */
@Configuration
class ResultPersistenceExecutorConfig {

	private static final int THREADS = 2;
	private static final AtomicInteger COUNTER = new AtomicInteger();

	@Bean(destroyMethod = "shutdown")
	ExecutorService resultSaveExecutor() {
		ThreadFactory factory = runnable -> {
			Thread thread = new Thread(runnable, "result-save-" + COUNTER.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
		return Executors.newFixedThreadPool(THREADS, factory);
	}
}
