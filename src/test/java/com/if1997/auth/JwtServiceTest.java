package com.if1997.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class JwtServiceTest {

	private static final String SECRET = "unit-test-secret-unit-test-secret-0123";
	private static final String OTHER_SECRET = "another-secret-another-secret-9876543";
	private static final Principal GUEST = new Principal(PrincipalType.GUEST, "guest-1", "손님");

	private final JwtConfig config = new JwtConfig();

	private JwtService serviceWith(String secret, Clock clock) {
		AuthProperties properties = new AuthProperties(secret, false, Duration.ofDays(1));
		return new JwtService(config.jwtEncoder(properties), config.jwtDecoder(properties), properties, clock);
	}

	@Test
	void 발급한_토큰을_읽으면_같은_Principal이_나온다() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		String token = service.issue(GUEST);

		assertThat(service.parse(token)).contains(GUEST);
	}

	@Test
	void 회원_토큰도_type이_그대로_나온다() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());
		Principal user = new Principal(PrincipalType.USER, "42", "회원");

		assertThat(service.parse(service.issue(user))).contains(user);
	}

	@Test
	void 비밀키가_다른_서버가_만든_토큰은_거절한다() {
		String forged = serviceWith(OTHER_SECRET, Clock.systemUTC()).issue(GUEST);

		assertThat(serviceWith(SECRET, Clock.systemUTC()).parse(forged)).isEmpty();
	}

	@Test
	void 만료된_토큰은_거절한다() {
		Clock longAgo = Clock.fixed(Instant.parse("2020-01-01T00:00:00Z"), ZoneOffset.UTC);
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		String expired = serviceWith(SECRET, longAgo).issue(GUEST);

		assertThat(service.parse(expired)).isEmpty();
	}

	@Test
	void 토큰이_아닌_문자열은_거절한다() {
		JwtService service = serviceWith(SECRET, Clock.systemUTC());

		assertThat(service.parse("not-a-jwt")).isEmpty();
		assertThat(service.parse("")).isEmpty();
	}

	@Test
	void 비밀키가_비어_있으면_시작할_때_실패한다() {
		assertThatThrownBy(() -> serviceWith("", Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> serviceWith(null, Clock.systemUTC())).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 비밀키가_32바이트보다_짧으면_시작할_때_실패한다() {
		assertThatThrownBy(() -> serviceWith("too-short", Clock.systemUTC()))
				.isInstanceOf(IllegalStateException.class);
	}
}
