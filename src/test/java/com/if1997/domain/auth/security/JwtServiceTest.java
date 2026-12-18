package com.if1997.domain.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.config.AuthProperties;

class JwtServiceTest {

	private static final String SECRET = "unit-test-secret-unit-test-secret-0123";
	private static final String OTHER_SECRET = "another-secret-another-secret-9876543";
	private static final Principal GUEST = new Principal(PrincipalType.GUEST, "guest-1", "손님");

	private final JwtConfig config = new JwtConfig();

	private JwtService serviceWith(String secret, Clock clock) {
		AuthProperties properties = new AuthProperties(secret, false, Duration.ofDays(1), 10, 10, 5);
		return new JwtService(config.jwtEncoder(properties), config.jwtDecoder(properties), properties, clock, new SimpleMeterRegistry());
	}

	@Test
	@DisplayName("발급한 토큰을 읽으면 같은 Principal이 나온다")
	void parsesIssuedTokenBackToSamePrincipal() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		String token = service.issue(GUEST);

		assertThat(service.parse(token)).contains(GUEST);
	}

	@Test
	@DisplayName("회원 토큰도 type이 그대로 나온다")
	void userTokenKeepsType() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());
		Principal user = new Principal(PrincipalType.USER, "42", "회원");

		assertThat(service.parse(service.issue(user))).contains(user);
	}

	@Test
	@DisplayName("비밀키가 다른 서버가 만든 토큰은 거절한다")
	void rejectsTokenSignedWithDifferentSecret() {
		String forged = serviceWith(OTHER_SECRET, Clock.systemUTC()).issue(GUEST);

		assertThat(serviceWith(SECRET, Clock.systemUTC()).parse(forged)).isEmpty();
	}

	@Test
	@DisplayName("만료된 토큰은 거절한다")
	void rejectsExpiredToken() {
		Clock longAgo = Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), ZoneOffset.UTC);
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		String expired = serviceWith(SECRET, longAgo).issue(GUEST);

		assertThat(service.parse(expired)).isEmpty();
	}

	@Test
	@DisplayName("토큰이 아닌 문자열은 거절한다")
	void rejectsNonTokenStrings() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		assertThat(service.parse("not-a-jwt")).isEmpty();
		assertThat(service.parse("")).isEmpty();
	}

	@Test
	@DisplayName("비밀키가 비어 있으면 시작할 때 실패한다")
	void failsToStartWhenSecretIsBlank() {
		assertThatThrownBy(() -> serviceWith("", Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> serviceWith(null, Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("비밀키가 32바이트보다 짧으면 시작할 때 실패한다")
	void failsToStartWhenSecretIsTooShort() {
		assertThatThrownBy(() -> serviceWith("too-short", Clock.systemUTC()))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	@DisplayName("로그인 유지가 꺼진 경우 보안 속성은 유지하고 세션 쿠키로 발급한다")
	void omitsMaxAgeForSessionCookies() {
		assertThat(AuthCookie.session("test", true).toString()).contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/;")
				.doesNotContain("Max-Age=");
	}

	@Test
	@DisplayName("다른 세션은 끊고 남기려는 세션만 유지한다")
	void revokesOtherSessionsButKeepsTheChosenOne() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());
		Principal member = new Principal(PrincipalType.USER, "42", "회원");
		String tokenA = service.issue(member);
		String tokenB = service.issue(member);
		String keepId = service.authenticate(tokenB).orElseThrow().id();

		service.revokeOtherSessions(member.id(), keepId);

		assertThat(service.parse(tokenA)).isEmpty();
		assertThat(service.parse(tokenB)).contains(member);
	}

	@Test
	@DisplayName("손님 세션은 끊지 않는다")
	void doesNotTouchGuestSessions() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());
		Principal member = new Principal(PrincipalType.USER, "42", "회원");
		String guestToken = service.issue(GUEST);

		service.revokeOtherSessions(member.id(), null);

		assertThat(service.parse(guestToken)).contains(GUEST);
	}
}
