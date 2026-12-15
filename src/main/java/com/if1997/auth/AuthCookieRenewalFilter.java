package com.if1997.auth;

import java.io.IOException;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.OnCommittedResponseWrapper;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * 게임 활동 요청이 성공하면 인증 쿠키를 새로 구워, 유효 기간을 그 시각부터 다시 센다 (PRD "인증, 손님, 권한").
 * 게임 활동은 혼자 하기 방을 남겨 두는 기준(RoomContext.recordActivity)과 같은 입력인 게임 시작, 주문, 준비 완료, 배속 변경, 긴급 매도다.
 * 손님과 로그인 유지 회원은 24시간, 일반 회원은 30분 동안 유효하다. 방 보관 시간은 별도다.
 *
 * 실제 상태 변경이 있는 성공(2xx) 응답에만 굽는다. 중복 요청은 컨트롤러가 skipRenewal로 제외한다. 실패한 요청과 게임 활동이 아닌 요청(GET /me, GET /state 등)은 늘리지 않는다.
 * 같은 사람(type, id, nickname)으로 다시 발급하고, 로그아웃하면 같은 세션의 토큰을 모두 거절한다.
 *
 * 컨트롤러가 본문을 쓰면 응답이 바로 나가 버려 그 뒤에는 헤더를 붙일 수 없다. 그래서 응답이 나가기 직전에
 * 상태 코드를 보고 붙이고(OnCommittedResponseWrapper), 본문 없이 끝난 응답(204)은 처리가 끝난 뒤에 붙인다.
 * JwtAuthenticationFilter 뒤에 두어야 누구의 요청인지 알 수 있다. 빈으로 등록하지 않는다 (JwtAuthenticationFilter와 같은 이유).
 */
public class AuthCookieRenewalFilter extends OncePerRequestFilter {

	/** 방 유지 기준이 되는 입력을 받는 요청들. 입력 종류가 늘면 여기에도 더한다. */
	private static final List<PathPattern> GAME_ACTIVITY_PATHS = List.of(
			PathPatternParser.defaultInstance.parse("/api/rooms/{roomId}/start"),
			PathPatternParser.defaultInstance.parse("/api/games/{gameId}/orders"),
			PathPatternParser.defaultInstance.parse("/api/games/{gameId}/ready"),
			PathPatternParser.defaultInstance.parse("/api/games/{gameId}/speed"),
			PathPatternParser.defaultInstance.parse("/api/games/{gameId}/emergency-sell"));

	private static final String SKIP = AuthCookieRenewalFilter.class.getName() + ".skip";

	public static void skipRenewal(HttpServletRequest request) {
		request.setAttribute(SKIP, true);
	}

	private final JwtService jwtService;

	public AuthCookieRenewalFilter(JwtService jwtService) {
		this.jwtService = jwtService;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		LoginSession session = isGameActivity(request) ? currentSession() : null;
		if (session == null) {
			chain.doFilter(request, response);
			return;
		}
		RenewingResponse renewing = new RenewingResponse(request, response, session);
		chain.doFilter(request, new ErrorAwareResponse(renewing));
		// 본문 없이 끝난 응답(준비 완료의 204)은 아직 나가지 않았으므로 여기서 붙인다. 예외가 올라오면 여기까지 오지 않는다.
		renewing.renewIfSuccessful();
	}

	private static boolean isGameActivity(HttpServletRequest request) {
		if (!HttpMethod.POST.matches(request.getMethod())) {
			return false;
		}
		PathContainer path = PathContainer.parsePath(
				request.getRequestURI().substring(request.getContextPath().length()));
		return GAME_ACTIVITY_PATHS.stream().anyMatch(pattern -> pattern.matches(path));
	}

	private static LoginSession currentSession() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		return authentication != null && authentication.getDetails() instanceof LoginSession session
				? session
				: null;
	}

	/** 응답이 나가기 직전에 한 번만, 성공한 응답일 때만 새 쿠키를 붙인다. */
	private final class RenewingResponse extends OnCommittedResponseWrapper {

		private final HttpServletRequest request;
		private final LoginSession session;
		private boolean decided;

		RenewingResponse(HttpServletRequest request, HttpServletResponse response, LoginSession session) {
			super(response);
			this.request = request;
			this.session = session;
		}

		@Override
		protected void onResponseCommitted() {
			renewIfSuccessful();
		}

		void renewIfSuccessful() {
			if (decided) {
				return;
			}
			decided = true;
			int status = getStatus();
			if (status < 200 || status >= 300 || isCommitted() || Boolean.TRUE.equals(request.getAttribute(SKIP))) {
				return;
			}
			jwtService.renew(session).ifPresent(cookie -> addHeader(HttpHeaders.SET_COOKIE, cookie.toString()));
		}

		void skip() {
			decided = true;
		}
	}

	/**
	 * sendError와 sendRedirect가 불리면 쿠키를 굽지 않게 미리 정해 둔다.
	 * OnCommittedResponseWrapper는 이 둘에서 상태 코드를 바꾸기 전에 onResponseCommitted를 부르는데,
	 * 그때의 상태 코드는 아직 200이라 그대로 두면 실패한 응답에 쿠키가 붙는다. 그쪽 메서드는 final이라 바깥에서 한 번 더 감싼다.
	 */
	private static final class ErrorAwareResponse extends HttpServletResponseWrapper {

		private final RenewingResponse renewing;

		ErrorAwareResponse(RenewingResponse renewing) {
			super(renewing);
			this.renewing = renewing;
		}

		@Override
		public void sendError(int sc) throws IOException {
			renewing.skip();
			super.sendError(sc);
		}

		@Override
		public void sendError(int sc, String msg) throws IOException {
			renewing.skip();
			super.sendError(sc, msg);
		}

		@Override
		public void sendRedirect(String location) throws IOException {
			renewing.skip();
			super.sendRedirect(location);
		}
	}
}
