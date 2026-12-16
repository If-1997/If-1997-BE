package com.if1997.domain.result.persistence;

import java.util.concurrent.Executor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * {@link ResultPersistenceListener}가 DB 쓰기를 넘기는 전용 스레드 풀. 게임 루프(4)의 타이머 스레드
 * 풀(서버 전체 방이 나눠 쓰는 4개)과 분리해서, 10a의 DB 왕복이 다른 방의 타이머를 막지 않게 한다.
 *
 * <p>종료는 두 가지를 같이 보장해야 한다(리뷰에서 지적됨, {@code destroyMethod = "close"}만으로는
 * 부족했다). 하나는 순서 — 이 풀이 비동기로 쓰는 JPA가 먼저 닫혀 버리면, 종료를 기다리는 동안에도
 * 저장이 실패한다. {@code @DependsOn("entityManagerFactory")}로 Spring이 이 빈을 entityManagerFactory
 * "보다 먼저" 정리하도록 강제한다(Spring은 의존하는 빈을 의존 대상보다 먼저 destroy한다). 다른 하나는
 * 시간 제한 — 무한정 기다리면 배포 시 종료 자체가 멈출 수 있으니, {@code ThreadPoolTaskExecutor}의
 * {@code setWaitForTasksToCompleteOnShutdown}+{@code setAwaitTerminationSeconds}로 "끝날 때까지
 * 기다리되, 최대 이만큼만"을 함께 건다.
 */
@Configuration
class ResultPersistenceExecutorConfig {

	private static final int THREADS = 2;
	private static final int AWAIT_TERMINATION_SECONDS = 10;

	@Bean
	@DependsOn("entityManagerFactory")
	Executor resultSaveExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(THREADS);
		executor.setMaxPoolSize(THREADS);
		executor.setThreadNamePrefix("result-save-");
		executor.setDaemon(true);
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
		return executor;
	}
}
