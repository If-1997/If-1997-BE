package com.if1997.domain.game.timer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * JDK 스케줄러로 만든 게임 타이머. 남은 시간은 주입된 Clock으로 계산한다.
 * 여러 방의 타이머가 서로 기다리지 않도록 스레드를 몇 개 둔다. 같은 방의 작업은 방 락으로 한 번에 하나만 돈다.
 */
@Component
public class ExecutorGameTimer implements GameTimer, DisposableBean {

	static final int THREADS = 4;

	private final Clock clock;
	private final ScheduledExecutorService executor;

	public ExecutorGameTimer(Clock clock) {
		this.clock = clock;
		AtomicInteger number = new AtomicInteger();
		this.executor = Executors.newScheduledThreadPool(THREADS, runnable -> {
			Thread thread = new Thread(runnable, "game-timer-" + number.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		});
	}

	@Override
	public Scheduled schedule(Instant at, Runnable task) {
		long delayNanos = Math.max(0, Duration.between(clock.instant(), at).toNanos());
		ScheduledFuture<?> future = executor.schedule(task, delayNanos, TimeUnit.NANOSECONDS);
		return () -> future.cancel(false);
	}

	@Override
	public void destroy() {
		executor.shutdownNow();
	}
}
