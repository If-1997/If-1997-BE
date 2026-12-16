package com.if1997.domain.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 서버가 확인한 연결 주소별로 신규 발급을 제한한다. 전달 헤더를 직접 신뢰하지 않는다. */
@Component
class LoginRateLimiter {
	static final int BURST = 60;
	static final int NICKNAME_BURST = 20;
	private static final Duration NICKNAME_INTERVAL = Duration.ofSeconds(1);
	private static final Duration INTERVAL = Duration.ofSeconds(30);
	private static final int MAX_SOURCES = 10000;
	private final Clock clock;
	private final Map<String, Instant> nicknames = new HashMap<>();
	private final Map<String, Instant> guests = new HashMap<>();
	private final Map<String, Instant> social = new HashMap<>();

	LoginRateLimiter(Clock clock) {
		this.clock = clock;
	}

	void guest(String address) {
		acquire(guests, address, BURST, INTERVAL, ErrorCode.LOGIN_RATE_LIMITED);
	}

	void social(String address) {
		acquire(social, address, BURST, INTERVAL, ErrorCode.LOGIN_RATE_LIMITED);
	}

	void nickname(String address) {
		acquire(nicknames, address, NICKNAME_BURST, NICKNAME_INTERVAL, ErrorCode.NICKNAME_RATE_LIMITED);
	}

	// 이미 사용한 횟수가 모두 회복되는 시각만 저장한다. 거절된 요청은 대기 시간을 늘리지 않는다.
	private synchronized void acquire(Map<String, Instant> deadlines, String address,
			int burst, Duration interval, ErrorCode limit) {
		Instant now = clock.instant();
		Instant until = deadlines.get(address);
		if (until == null && deadlines.size() >= MAX_SOURCES) {
			throw new ApiException(limit);
		}
		Instant next = (until == null || until.isBefore(now) ? now : until).plus(interval);
		if (next.isAfter(now.plus(interval.multipliedBy(burst)))) {
			throw new ApiException(limit);
		}
		deadlines.put(address, next);
	}

	@Scheduled(fixedDelay = 30000)
	synchronized void expire() {
		Instant now = clock.instant();
		nicknames.values().removeIf(until -> !until.isAfter(now));
		guests.values().removeIf(until -> !until.isAfter(now));
		social.values().removeIf(until -> !until.isAfter(now));
	}
}
