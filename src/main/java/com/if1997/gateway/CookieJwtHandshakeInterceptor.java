package com.if1997.gateway;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import com.if1997.auth.AuthCookie;
import com.if1997.auth.JwtService;
import com.if1997.auth.LoginSession;

import jakarta.servlet.http.Cookie;

/**
 * 핸드셰이크 때 쿠키의 JWT를 읽어 Principal을 세션 속성에 넣는다 (F2-1).
 * 쿠키가 없거나 읽을 수 없으면 401로 연결을 거절한다. /ws는 HTTP 보안에서 열려 있으므로 여기서 직접 확인한다.
 */
public class CookieJwtHandshakeInterceptor implements HandshakeInterceptor {

	static final String PRINCIPAL_ATTRIBUTE = "if1997.principal";

	private final JwtService jwtService;

	public CookieJwtHandshakeInterceptor(JwtService jwtService) {
		this.jwtService = jwtService;
	}

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler wsHandler, Map<String, Object> attributes) {
		Optional<LoginSession> principal = tokenOf(request).flatMap(jwtService::authenticate);
		if (principal.isEmpty()) {
			response.setStatusCode(HttpStatus.UNAUTHORIZED);
			return false;
		}
		attributes.put(PRINCIPAL_ATTRIBUTE, principal.get().principal());
		attributes.put(LoginSession.class.getName(), principal.get());
		return true;
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler wsHandler, Exception exception) {
	}

	private static Optional<String> tokenOf(ServerHttpRequest request) {
		if (!(request instanceof ServletServerHttpRequest servletRequest)) {
			return Optional.empty();
		}
		Cookie[] cookies = servletRequest.getServletRequest().getCookies();
		if (cookies == null) {
			return Optional.empty();
		}
		return Arrays.stream(cookies)
				.filter(cookie -> AuthCookie.NAME.equals(cookie.getName()))
				.map(Cookie::getValue)
				.findFirst();
	}
}
