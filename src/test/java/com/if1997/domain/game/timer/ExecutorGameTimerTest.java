package com.if1997.domain.game.timer;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.if1997.domain.game.service.MutableClock;

/** 게임 시간을 기다리지 않는다. 이미 지난 시각의 작업이 바로 도는지만 본다. */
class ExecutorGameTimerTest {

	@Test
	void 시각이_이미_지났으면_바로_실행한다() throws Exception {
		MutableClock clock = new MutableClock(Instant.parse("2026-12-12T06:00:00Z"));
		ExecutorGameTimer timer = new ExecutorGameTimer(clock);
		try {
			CountDownLatch ran = new CountDownLatch(1);

			timer.schedule(clock.instant().minusSeconds(1), ran::countDown);

			assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
		} finally {
			timer.destroy();
		}
	}
}
