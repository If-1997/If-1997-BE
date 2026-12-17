package com.if1997.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.LoginSession;
import com.if1997.domain.game.service.MutableClock;
import com.if1997.global.exception.ApiException;

class LoginFlowsTest {
	private final MutableClock clock = new MutableClock(Instant.now());
	private final LoginFlows flows = new LoginFlows(clock, new AuthProperties("", false, Duration.ofDays(1), 10, 10, 1), new SimpleMeterRegistry());

	@Test
	@DisplayName("콜백과 가입 대기는 서로 대신 사용할 수 없으며 각 단계에서 한 번만 꺼낸다")
	void claimsOnlyTheExpectedLoginStepOnce() {
		var options = new LoginFlows.Options(LoginProvider.GOOGLE, false, "/enter");
		String callback = java.net.HttpCookie.parse(flows.begin(options, null, "nonce", "state")).getFirst().getValue();
		assertThat(flows.claimSignup(callback, LoginProvider.GOOGLE)).isNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, null)).isNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, "state")).isNotNull();
		assertThat(flows.claimCallback(callback, LoginProvider.GOOGLE, "state")).isNull();
		assertThat(flows.finish(callback)).isTrue();

		String signup = java.net.HttpCookie.parse(flows.signup(options, "account")).getFirst().getValue();
		assertThat(flows.claimCallback(signup, LoginProvider.GOOGLE, "state")).isNull();
		assertThat(flows.claimSignup(signup, LoginProvider.NAVER)).isNull();
		assertThat(flows.claimSignup(signup, LoginProvider.GOOGLE)).isNotNull();
		assertThat(flows.claimSignup(signup, LoginProvider.GOOGLE)).isNull();
	}

	@Test
	@DisplayName("인증 쿠키와 대기 쿠키의 보안 속성은 같고 경로와 수명은 구분한다")
	void sharesCookieProtectionButKeepsIndependentScope() {
		var secureFlows = new LoginFlows(clock, new AuthProperties("", true, Duration.ofDays(1), 10, 10, 1), new SimpleMeterRegistry());
		var options = new LoginFlows.Options(LoginProvider.GOOGLE, false, "/enter");
		String pending = secureFlows.begin(options, null, "nonce", "state");
		String session = AuthCookie.expire(true).toString();
		for (String cookie : java.util.List.of(pending, session, secureFlows.clearCookie())) {
			assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Lax");
		}
		assertThat(pending).contains("Path=/api/auth;", "Max-Age=300;");
		assertThat(session).contains("Path=/;", "Max-Age=0;");
		assertThat(secureFlows.clearCookie()).contains("Path=/api/auth;", "Max-Age=0;");
	}

	@Test
	@DisplayName("계정 변경 확인은 같은 세션에서만 가능하고 5분이 지나면 만료된다")
	void expiresConfirmationAndBindsItToSession() {
		var session = org.mockito.Mockito.mock(LoginSession.class);
		org.mockito.Mockito.when(session.id()).thenReturn("session");
		var proof = new AccountProof("session", LoginProvider.NAVER, AccountChangePlan.Operation.LINK, "first");
		var options = LoginFlows.Options.verify(LoginProvider.NAVER, proof);
		var plan = new AccountChangePlan(proof.change("second"), null, AccountChangePlan.Operation.LINK);
		var browser = java.net.HttpCookie.parse(flows.confirmation(options, plan)).getFirst().getValue();
		assertThat(flows.pendingChange(browser, session).plan()).isEqualTo(plan);
		var stranger = org.mockito.Mockito.mock(LoginSession.class);
		assertThatThrownBy(() -> flows.pendingChange(browser, stranger)).isInstanceOf(ApiException.class);
		clock.set(clock.instant().plusSeconds(300));
		assertThatThrownBy(() -> flows.pendingChange(browser, session)).isInstanceOf(ApiException.class);
	}
}
