package com.if1997.domain.member.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberLocksTest {
	private final MemberLocks locks = new MemberLocks();

	@Test
	@DisplayName("다른 ID가 같은 잠금을 써도 예외가 난 뒤 다른 스레드에서 두 회원을 잠글 수 있다")
	void releasesCollidingLocksAfterFailure() throws Exception {
		assertThat(locks.index("Aa")).isEqualTo(locks.index("BB"));
		assertThatThrownBy(() -> {
			try (var ignored = locks.acquire("Aa", "BB")) {
				throw new IllegalStateException();
			}
		}).isInstanceOf(IllegalStateException.class);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			assertThat(executor.submit(() -> {
				try (var ignored = locks.acquire("BB", "Aa")) {
					return true;
				}
			}).get(3, TimeUnit.SECONDS)).isTrue();
		}
	}

	@Test
	@DisplayName("두 회원을 역순으로 요청해도 같은 순서로 획득하고 동시에 진입하지 않는다")
	void ordersBothMembers() throws Exception {
		var ready = new CountDownLatch(2);
		var inside = new AtomicInteger();
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var a = executor.submit(() -> enter("1", "2", ready, inside));
			var b = executor.submit(() -> enter("2", "1", ready, inside));
			assertThat(a.get(3, TimeUnit.SECONDS)).isOne();
			assertThat(b.get(3, TimeUnit.SECONDS)).isOne();
		}
	}

	private int enter(String first, String second, CountDownLatch ready, AtomicInteger inside) throws Exception {
		ready.countDown();
		assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue();
		try (var ignored = locks.acquire(first, second)) {
			int count = inside.incrementAndGet();
			inside.decrementAndGet();
			return count;
		}
	}
}
