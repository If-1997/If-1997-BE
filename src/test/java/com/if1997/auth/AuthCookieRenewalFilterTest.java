package com.if1997.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 게임 활동(게임 시작, 주문, 준비 완료)이 성공한 응답에만 인증 쿠키를 다시 굽는지 확인한다.
 * 컨트롤러 대신 응답을 직접 쓰는 FilterChain을 넣어, 본문이 있는 응답과 없는 응답, 실패한 응답을 따로 만든다.
 */
class AuthCookieRenewalFilterTest {

	private static final String SECRET = "unit-test-secret-unit-test-secret-0123";
	private static final Duration TTL = Duration.ofHours(24);
	private static final Principal GUEST = new Principal(PrincipalType.GUEST, "guest-1", "손님");
	private static final AuthProperties PROPERTIES = new AuthProperties(SECRET, false, TTL);

	private final JwtConfig config = new JwtConfig();
	private final JwtDecoder decoder = config.jwtDecoder(PROPERTIES);
	private final JwtService jwtService = jwtServiceAt(Clock.systemUTC());
	private final AuthCookieRenewalFilter filter = new AuthCookieRenewalFilter(jwtService, PROPERTIES);

	private JwtService jwtServiceAt(Clock clock) {
		return new JwtService(config.jwtEncoder(PROPERTIES), decoder, PROPERTIES, clock);
	}

	@AfterEach
	void clearLogin() {
		SecurityContextHolder.clearContext();
	}

	private static void loginAs(Principal principal) {
		SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
				principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.type().name()))));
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
	void 게임_시작과_주문과_준비_완료가_성공하면_같은_사람의_쿠키를_다시_굽는다() throws Exception {
		loginAs(GUEST);
		String[] paths = {"/api/rooms/room-1/start", "/api/games/game-1/orders", "/api/games/game-1/ready"};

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
	void 본문_없이_끝난_204_응답에도_쿠키를_다시_굽는다() throws Exception {
		loginAs(GUEST);

		MockHttpServletResponse response = run("POST", "/api/games/game-1/ready", respondingWithoutBody(204));

		assertThat(response.getStatus()).isEqualTo(204);
		assertThat(jwtService.parse(renewedToken(response))).contains(GUEST);
	}

	@Test
	void 발급_23시간째에_게임_활동을_하면_새_토큰은_그_시각부터_24시간_유효하다() throws Exception {
		Instant now = Instant.now();
		Clock issuedLongAgo = Clock.fixed(now.minus(Duration.ofHours(23)), ZoneOffset.UTC);
		String oldToken = jwtServiceAt(issuedLongAgo).issue(GUEST);
		Instant oldExpiry = decoder.decode(oldToken).getExpiresAt();
		loginAs(jwtService.parse(oldToken).orElseThrow());

		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders", respondingWithBody(200));

		Instant newExpiry = decoder.decode(renewedToken(response)).getExpiresAt();
		assertThat(Duration.between(now, oldExpiry)).isLessThanOrEqualTo(Duration.ofHours(1));
		assertThat(Duration.between(now, newExpiry)).isBetween(TTL.minusMinutes(1), TTL.plusMinutes(1));
		assertThat(jwtService.parse(renewedToken(response))).contains(GUEST);
	}

	// ---- 다시 굽지 않는 경우 ----

	@Test
	void 실패한_게임_활동에는_쿠키를_굽지_않는다() throws Exception {
		loginAs(GUEST);

		for (int status : new int[] {400, 403, 404, 409, 422, 500}) {
			MockHttpServletResponse withBody = run("POST", "/api/games/game-1/orders", respondingWithBody(status));
			MockHttpServletResponse withoutBody = run("POST", "/api/games/game-1/ready", respondingWithoutBody(status));

			assertThat(withBody.getHeader(HttpHeaders.SET_COOKIE)).as("본문 있음 " + status).isNull();
			assertThat(withoutBody.getHeader(HttpHeaders.SET_COOKIE)).as("본문 없음 " + status).isNull();
		}
	}

	@Test
	void sendError로_끝난_응답에는_쿠키를_굽지_않는다() throws Exception {
		loginAs(GUEST);

		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders",
				(request, res) -> ((HttpServletResponse) res).sendError(400));

		assertThat(response.getStatus()).isEqualTo(400);
		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	void 처리_중에_예외가_올라오면_쿠키를_굽지_않는다() {
		loginAs(GUEST);
		MockHttpServletResponse response = new MockHttpServletResponse();

		assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("POST", "/api/games/game-1/ready"),
				response, (request, res) -> {
					throw new ServletException("처리 실패");
				})).isInstanceOf(ServletException.class);

		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}

	@Test
	void 게임_활동이_아닌_요청은_성공해도_쿠키를_굽지_않는다() throws Exception {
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
	void 로그인하지_않은_요청에는_쿠키를_굽지_않는다() throws Exception {
		MockHttpServletResponse response = run("POST", "/api/games/game-1/orders", respondingWithBody(200));

		assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
	}
}
