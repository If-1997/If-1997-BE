package com.if1997.domain.auth.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.auth.dto.response.AccountAuthorizationResponse;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 인증 대기와 가입 대기를 합산한다. 외부 통신과 DB 접근 중에는 잠금을 잡지 않는다. */
@Component
class LoginFlows {
	static final String COOKIE = "if1997_login";
	private static final Duration WINDOW = Duration.ofMinutes(5);
	private final Clock clock;
	private final AuthProperties properties;
	private final Map<String, Pending> flows = new HashMap<>();
	// 이미 시작한 콜백은 재사용할 수 없지만, 외부 통신 중에도 로그아웃이나 새 로그인으로 취소할 수 있다.
	private final Map<String, Pending> processing = new HashMap<>();

	LoginFlows(Clock clock, AuthProperties properties, MeterRegistry registry) {
		this.clock = clock;
		this.properties = properties;
		// flows/processing은 synchronized 메서드로만 바뀌는 일반 HashMap이라, 샘플링 함수도 같은
		// 모니터를 타야 임의의 스레드에서 호출돼도 안전하다(F15-2, WS 세션 게이지와 같은 트릭).
		registry.gauge("auth.login.pending", this, self -> {
			synchronized (self) {
				return self.flows.size() + self.processing.size();
			}
		});
	}

	record Options(LoginProvider provider, boolean remember, String returnTo, AccountProof proof) {
		Options(LoginProvider provider, boolean remember, String returnTo) {
			this(provider, remember, returnTo, null);
		}

		static Options verify(LoginProvider provider, AccountProof proof) {
			return new Options(provider, false, "/enter", proof);
		}
	}

	record Confirmation(AccountChangePlan plan, String token) {
		AccountAuthorizationResponse.Preview preview() {
			return new AccountAuthorizationResponse.Preview(plan.operation(), plan.verified().target(),
					plan.source() == null ? null : plan.source().nickname(), token);
		}
	}

	record Pending(Options options, String nonce, String state, String accountId, Instant until, Confirmation change) {
	}

	synchronized String begin(Options options, String previous, String nonce, String state) {
		cancel(previous);
		return store(new Pending(options, nonce, state, null, clock.instant().plus(WINDOW), null));
	}

	synchronized String signup(Options options, String accountId) {
		return store(new Pending(options, null, null, accountId, clock.instant().plus(WINDOW), null));
	}

	synchronized String confirmation(Options options, AccountChangePlan plan) {
		return store(new Pending(options, null, null, null, clock.instant().plus(WINDOW),
				new Confirmation(plan, UUID.randomUUID().toString())));
	}

	synchronized Confirmation pendingChange(String browser, LoginSession session) {
		Pending pending = flows.get(browser);
		if (pending == null || pending.change() == null || !clock.instant().isBefore(pending.until())
				|| !pending.options().proof().sessionId().equals(session.id())) {
			throw new ApiException(ErrorCode.ACCOUNT_VERIFICATION_FAILED);
		}
		return pending.change();
	}

	synchronized Confirmation confirm(String browser, LoginSession session, String token, AccountChangePlan.Operation action) {
		Confirmation change = pendingChange(browser, session);
		if (!change.token().equals(token) || change.plan().operation() != action) {
			throw new ApiException(ErrorCode.ACCOUNT_VERIFICATION_FAILED);
		}
		flows.remove(browser);
		return change;
	}

	/** 중복된 이름만 다시 입력한다. 최초 가입 대기 만료 시각은 연장하지 않는다. */
	synchronized boolean retrySignup(String browser) {
		var pending = processing.remove(browser);
		if (pending == null || pending.accountId() == null || !clock.instant().isBefore(pending.until())) return false;
		flows.put(browser, pending);
		return true;
	}

	private String store(Pending pending) {
		if (flows.size() + processing.size() >= properties.maxPendingLogins()) {
			throw new ApiException(ErrorCode.LOGIN_CAPACITY);
		}
		String browser = UUID.randomUUID().toString();
		flows.put(browser, pending);
		return cookie(browser, WINDOW);
	}

	Pending claimCallback(String browser, LoginProvider provider, String state) {
		return claim(browser, provider, pending -> state != null && state.equals(pending.state()));
	}

	Pending claimSignup(String browser, LoginProvider provider) {
		return claim(browser, provider, pending -> pending.accountId() != null);
	}

	private synchronized Pending claim(String browser, LoginProvider provider, Predicate<Pending> matches) {
		Pending pending = flows.get(browser);
		if (pending == null || pending.options().provider() != provider || !clock.instant().isBefore(pending.until())
				|| !matches.test(pending)) {
			return null;
		}
		processing.put(browser, flows.remove(browser));
		return pending;
	}

	/** 외부 통신과 DB 조회가 끝난 뒤, 쿠키를 발급하기 직전에 취소와 만료를 확인한다. */
	synchronized boolean finish(String browser) {
		Pending pending = processing.remove(browser);
		return pending != null && clock.instant().isBefore(pending.until());
	}

	synchronized void cancel(String browser) {
		flows.remove(browser);
		processing.remove(browser);
	}

	@Scheduled(fixedDelay = 30000)
	synchronized void expirePending() {
		Instant now = clock.instant();
		flows.values().removeIf(flow -> !now.isBefore(flow.until()));
		processing.values().removeIf(flow -> !now.isBefore(flow.until()));
	}

	String clearCookie() {
		return cookie("", Duration.ZERO);
	}

	private String cookie(String value, Duration ttl) {
		return AuthCookie.pending(COOKIE, value, properties.cookieSecure(), ttl);
	}

	static LoginProvider provider(String path) {
		return switch (path) {
			case "naver" -> LoginProvider.NAVER;
			case "google" -> LoginProvider.GOOGLE;
			default -> throw new ApiException(ErrorCode.INVALID_REQUEST);
		};
	}
}
