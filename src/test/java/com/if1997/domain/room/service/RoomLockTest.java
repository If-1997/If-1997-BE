package com.if1997.domain.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class RoomLockTest {

	private static Room newRoom() {
		Principal creator = new Principal(PrincipalType.GUEST, "a", "손님");
		return Room.create("room-1", "ABC234", GameMode.MULTI, creator, Instant.EPOCH, 4);
	}

	@Test
	void withLock은_작업의_결과를_그대로_돌려준다() {
		assertThat(newRoom().withLock(() -> 42)).isEqualTo(42);
	}

	@Test
	void 같은_방의_withLock_작업은_동시에_하나만_실행된다() throws Exception {
		Room room = newRoom();
		int threads = 16;
		int rounds = 200;
		AtomicInteger running = new AtomicInteger();
		AtomicInteger maxRunning = new AtomicInteger();
		int[] counter = {0};
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < threads; t++) {
				futures.add(executor.submit(() -> {
					start.await();
					for (int r = 0; r < rounds; r++) {
						room.withLock(() -> {
							maxRunning.accumulateAndGet(running.incrementAndGet(), Math::max);
							counter[0]++;
							running.decrementAndGet();
							return null;
						});
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(10, TimeUnit.SECONDS);
			}
		} finally {
			executor.shutdownNow();
		}

		assertThat(maxRunning.get()).isEqualTo(1);
		assertThat(counter[0]).isEqualTo(threads * rounds);
	}

	@Test
	void 작업이_예외를_던져도_락이_풀려_다음_작업이_실행된다() throws Exception {
		Room room = newRoom();

		assertThatThrownBy(() -> room.withLock(() -> {
			throw new IllegalStateException("실패");
		})).isInstanceOf(IllegalStateException.class);

		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<Integer> other = executor.submit(() -> room.withLock(() -> 1));
			assertThat(other.get(1, TimeUnit.SECONDS)).isEqualTo(1);
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void 다른_방의_withLock은_서로_기다리지_않는다() throws Exception {
		Room first = newRoom();
		Room second = newRoom();
		CountDownLatch insideFirst = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> holder = executor.submit(() -> first.withLock(() -> {
				insideFirst.countDown();
				try {
					release.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return null;
			}));
			assertThat(insideFirst.await(1, TimeUnit.SECONDS)).isTrue();

			Future<Integer> other = executor.submit(() -> second.withLock(() -> 2));
			assertThat(other.get(1, TimeUnit.SECONDS)).isEqualTo(2);

			release.countDown();
			holder.get(1, TimeUnit.SECONDS);
		} finally {
			executor.shutdownNow();
		}
	}
}
