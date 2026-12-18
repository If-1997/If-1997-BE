package com.if1997.domain.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.config.AuthProperties;
import com.if1997.domain.game.service.MutableClock;

/**
 * 게임 활동(게임 시작, 주문, 준비 완료)이 성공한 응답에만 인증 쿠키를 다시 굽는지 확인한다.
 * 컨트롤러 대신 응답을 직접 쓰는 FilterChain을 넣어, 본문이 있는 응답과 없는 응답, 실패한 응답을 따로 만든다.
 */
class AuthCookieRenewalFilterTest {

	private static final String SECRET = "unit-test-secret-unit-test-secret-0123";
	private static final Duration TTL = Duration.ofHours(24);
	private static final Principal GUEST = new Principal(PrincipalType.GUEST, "guest-1", "손님");
	private static final AuthProperties PROPERTIES = new AuthProperties(SECRET, false, TTL, 10, 10, 5);

	private final JwtConfig config = new JwtConfig();
	private final JwtDecoder decoder = config.jwtDecoder(PROPERTIES);
	private final MutableClock clock = new MutableClock(Instant.now());
	private final JwtService jwtService = jwtServiceAt(clock);
	private final AuthCookieRenewalFilter filter = new AuthCookieRenewalFilter(jwtService);

	private JwtService jwtServiceAt(Clock clock) {
		return new JwtService(config.jwtEncoder(PROPERTIES), decoder, PROPERTIES, clock, new SimpleMeterRegistry());
	}

	@AfterEach
	void clearLogin() {
		SecurityContextHolder.clearContext();
	}

	private void loginAs(Principal principal) {
		loginWith(jwtService.issue(principal));
	}

	private void loginWith(String token) {
		LoginSession session = jwtService.authenticate(token).orElseThrow();
		Principal principal = session.principal();
		var auth = UsernamePasswordAuthenticationToken.authenticated(
				principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.type().name())));
		auth.setDetails(session);
		SecurityContextHolder.getContext().setAuthentication(auth);
	}

	/** 본문을 쓰고 내보내는 컨트롤러 흉내 (Jackson이 본문을 쓴 뒤 flush 하는 것과 같다). */
	private static FilterChain respondingWithBody(int status) {
		return (request, response) -> {
			HttpServletResponse http = (HttpServletResponse) response;
			http.setStatus(status);
			http.getOutputStream().write("{}".getBytes());
			http.getOutputStream().flush();
		};
	}

	/** 본문 없이 상태 코드만 정하는 컨트롤러 흉내 (준비 완료의 204). */
	private static FilterChain respondingWithoutBody(int status) {
		return (request, response) -> ((HttpServletResponse) response).setStatus(status);
	}

	private MockHttpServletResponse run(String method, String path, FilterChain chain) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		filter.doFilter(new MockHttpServletRequest(method, path), response, chain);
		return response;
	}

	private static String renewedToken(MockHttpServletResponse response) {
		jakarta.servlet.http.Cookie cookie = response.getCookie(AuthCookie.NAME);
		return cookie == null ? null : cookie.getValue();
	}

	// ---- 성공한 게임 활동 ----

	@Test
	@DisplayName("게임 시작, 주문, 준비 완료, 배속 변경, 긴급 매도가 성공하면 같은 사용자의 쿠키를 갱신한다")
	void renewsCookieAfterSuccessfulGameActivity() throws Exception {
		loginAs(GUEST);
		String[] paths = {"/api/rooms/room-1/start", "/api/games/game-1/orders", "/api/games/game-1/ready",
				"/api/games/game-1/speed", "/api/games/game-1/emergency-sell"};

		for (String path : paths) {
			MockHttpServletResponse response = run("POST", path, respondingWithBody(200));

			assertThat(response.getHeaders(HttpHeaders.SET_COOKIE)).as(path).hasSize(1);
			assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).as(path)
					.startsWith(AuthCookie.NAME + "=")
					.contains("HttpOnly", "SameSite=Lax", "Path=/", "Max-Age=86400");
			assertThat(jwtService.parse(renewedToken(response))).as(path).contains(GUEST);
		}
	}

	@Test
	@DisplayName("본문 없는 204 응답에도 인증 쿠키를 갱신한다")
	void renewsCookieOnNoContent() throws Exception {
		loginAs(GUEST);

		MockHttpServletResponse response = run("POST", "/api/games/game-1/ready", respondingWithoutBody(204));

		assertThat(response.getStatus()).isEqualTo(204);
		assertThat(jwtService.parse(renewedToken(response))).contains(GUEST);
	}

	@Test
	@DisplayName("발급 23시간 뒤 활동하면 그 시점부터 손님 토큰이 24시간 유효하다")
	void extendsGuestExpiryFromLastActivity() throws Exception {
		Instant now = Instant.now();
		clock.set(now.minus(Duration.ofHours(23)));
		String oldToken = jwtService.issue(GUEST);
		clock.set(now);
		Instant oldExpiry = decoder.decode(oldToken).getExpiresAt();
		loginWith(oldToken);

		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders", respondingWithBody(200));

		Instant newExpiry = decoder.decode(renewedToken(response)).getExpiresAt();
		assertThat(Duration.between(now, oldExpiry)).isLessThanOrEqualTo(Duration.ofHours(1));
		assertThat(Duration.between(now, newExpiry)).isBetween(TTL.minusMinutes(1), TTL.plusMinutes(1));
		assertThat(jwtService.parse(renewedToken(response))).contains(GUEST);
	}

	// ---- 다시 굽지 않는 경우 ----

	@Test
	@DisplayName("실패한 게임 활동에는 쿠키를 갱신하지 않는다")
	void skipsRenewalOnFailedActivity() throws Exception {
		loginAs(GUEST);

		for (int status : new int[] {400, 403, 404, 409, 422, 500}) {
			MockHttpServletResponse withBody = run("POST", "/api/games/game-1/orders", respondingWithBody(status));
			MockHttpServletResponse withoutBody = run("POST", "/api/games/game-1/ready", respondingWithoutBody(status));

			assertThat(withBody.getHeader(HttpHeaders.SET_COOKIE)).as("본문 있음 " + status).isNull();
			assertThat(withoutBody.getHeader(HttpHeaders.SET_COOKIE)).as("본문 없음 " + status).isNull();
		}
	}

	@Test
	@DisplayName("sendError로 끝난 응답에는 쿠키를 갱신하지 않는다")
	void skipsRenewalOnSendError() throws Exception {
		loginAs(GUEST);

		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders",
				(request, res) -> ((HttpServletResponse) res).sendError(400));

		assertThat(response.getStatus()).isEqualTo(400);
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	@DisplayName("요청 처리 중 예외가 발생하면 쿠키를 갱신하지 않는다")
	void skipsRenewalOnException() {
		loginAs(GUEST);
		MockHttpServletResponse response = new MockHttpServletResponse();

		assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("POST", "/api/games/game-1/ready"),
				response, (request, res) -> {
					throw new ServletException("처리 실패");
				})).isInstanceOf(ServletException.class);

		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	@DisplayName("게임 활동에 해당하지 않는 요청은 성공해도 쿠키를 갱신하지 않는다")
	void skipsRenewalOutsideGameActivity() throws Exception {
		loginAs(GUEST);
		String[][] requests = {
				{"GET", "/api/me"},
				{"GET", "/api/games/game-1/state"},
				{"GET", "/api/games/game-1/portfolio"},
				{"GET", "/api/games/game-1/orders"},
				{"POST", "/api/rooms"},
				{"POST", "/api/rooms/room-1/leave"},
				{"POST", "/api/rooms/room-1/abandon"},
				{"POST", "/api/games/game-1/orders/extra"},
		};

		for (String[] request : requests) {
			MockHttpServletResponse response = run(request[0], request[1], respondingWithBody(200));

			assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).as(request[0] + " " + request[1]).isNull();
		}
	}

	@Test
	@DisplayName("로그인하지 않은 요청에는 쿠키를 발급하지 않는다")
	void skipsRenewalForAnonymousRequest() throws Exception {
		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders", respondingWithBody(200));

		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	@DisplayName("회원의 미활동 시간이 만료되면 연결된 소켓을 닫고 쿠키 갱신을 거절한다")
	void memberIdleTimeoutClosesAttachedSocketsAndPreventsRenewal() throws Exception {
		Instant now = Instant.now();
		Principal member = new Principal(PrincipalType.USER, "75008", "시간검증");
		clock.set(now);
		String token = jwtService.start(member, false).cookie().getValue();
		loginWith(token);
		var session = jwtService.authenticate(token).orElseThrow();
		var closes = new java.util.concurrent.atomic.AtomicInteger();
		jwtService.attach(session, "tab", closes::incrementAndGet);

		clock.set(now.plusSeconds(29 * 60));
		var response = run("POST", "/api/games/play/speed", respondingWithoutBody(204));
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).doesNotContain("Max-Age");
		clock.set(now.plusSeconds(31 * 60));
		jwtService.expireIdleSessions();
		assertThat(closes.get()).isZero();
		assertThat(jwtService.parse(token)).isEmpty();
		assertThat(jwtService.parse(renewedToken(response))).contains(member);
		run("GET", "/api/games/play/state", respondingWithBody(200));

		clock.set(now.plusSeconds(59 * 60));
		jwtService.expireIdleSessions();
		jwtService.expireIdleSessions();
		assertThat(closes.get()).isOne();
		assertThat(jwtService.renew(session)).isEmpty();
		assertThat(jwtService.parse(renewedToken(response))).isEmpty();
	}

	@Test
	@DisplayName("손님 세션 한도는 회원과 독립적이며 로그아웃하거나 만료되면 다시 사용할 수 있다")
	void guestCapacityIsIndependentAndCanBeReusedAfterLogoutOrExpiry() {
		var properties = new AuthProperties(SECRET, false, TTL, 1, 1, 1);
		var jwt = new JwtService(config.jwtEncoder(properties), decoder, properties, clock, new SimpleMeterRegistry());
		var guest = jwt.authenticate(jwt.issue(GUEST)).orElseThrow();
		assertThatThrownBy(() -> jwt.issue(GUEST)).isInstanceOf(com.if1997.global.exception.ApiException.class);
		var member = new Principal(PrincipalType.USER, "1", "회원");
		assertThat(jwt.parse(jwt.issue(member))).contains(member);
		jwt.logout(guest);
		jwt.logout(guest);
		jwt.issue(GUEST);
		assertThatThrownBy(() -> jwt.issue(GUEST)).isInstanceOf(com.if1997.global.exception.ApiException.class);
		clock.set(clock.instant().plus(TTL));
		jwt.expireIdleSessions();
		assertThat(jwt.issue(GUEST)).isNotBlank();
	}

	@Test
	@DisplayName("인증 직후 유휴 만료 시각을 넘기면 정리 작업 전에도 세션을 되살리지 않는다")
	void refusesRenewalIfSessionExpiresDuringRequest() throws Exception {
		Instant now = Instant.now();
		clock.set(now);
		var member = new Principal(PrincipalType.USER, "750080", "검증회원");
		String token = jwtService.start(member, false).cookie().getValue();
		clock.set(now.plusSeconds(1798));
		loginWith(token);
		var response = run("POST", "/api/games/play/ready", (request, result) -> {
			clock.set(now.plusSeconds(1801));
			respondingWithoutBody(204).doFilter(request, result);
		});
		assertThat(response.getStatus()).isEqualTo(204);
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
		assertThat(jwtService.parse(token)).isEmpty();
	}
}
