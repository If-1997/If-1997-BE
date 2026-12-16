package com.if1997.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.if1997.domain.game.service.MutableClock;
import com.if1997.global.exception.ApiException;

class LoginRateLimiterTest {
	private final MutableClock clock = new MutableClock(Instant.now());

	@Test
	@DisplayName("로그인 요청 한도는 주소와 로그인 유형별로 분리되며 시간이 지나면 회복된다")
	void loginQuotaRefillsWithoutBlockingOtherAddressesOrProviders() {
		var limiter = new LoginRateLimiter(clock);
		for (int i = 0; i < LoginRateLimiter.BURST; i++) {
			limiter.guest("one");
		}
		assertThatThrownBy(() -> limiter.guest("one")).isInstanceOfSatisfying(ApiException.class,
				e -> assertThat(e.errorCode()).isEqualTo(com.if1997.global.exception.ErrorCode.LOGIN_RATE_LIMITED));
		limiter.social("one");
		limiter.guest("two");
		clock.set(clock.instant().plusSeconds(30));
		limiter.guest("one");
		assertThatThrownBy(() -> limiter.guest("one")).isInstanceOf(ApiException.class);
	}

	@Test
	@DisplayName("닉네임 확인은 로그인과 별도 한도를 쓰고 1초에 한 건만 회복한다")
	void restoresOneNicknameCheckPerSecond() {
		var limiter = new LoginRateLimiter(clock);
		for (int i = 0; i < LoginRateLimiter.NICKNAME_BURST; i++) limiter.nickname("one");
		limiter.guest("one");
		limiter.social("one");
		clock.set(clock.instant().plusMillis(999));
		assertThatThrownBy(() -> limiter.nickname("one")).isInstanceOf(ApiException.class);
		clock.set(clock.instant().plusMillis(1));
		limiter.nickname("one");
		assertThatThrownBy(() -> limiter.nickname("one")).isInstanceOf(ApiException.class);
	}
}
