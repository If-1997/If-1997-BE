package com.if1997.gateway.transport;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.http.Cookie;

import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import com.if1997.contract.auth.SessionAccess;
import com.if1997.contract.room.RoomAccess;

/**
 * 핸드셰이크 때 쿠키의 JWT를 읽어 Principal을 세션 속성에 넣는다 (F2-1).
 * 쿠키가 없거나 읽을 수 없으면 401로 연결을 거절한다. /ws는 HTTP 보안에서 열려 있으므로 여기서 직접 확인한다.
 */
public class CookieJwtHandshakeInterceptor implements HandshakeInterceptor {

	static final String PRINCIPAL_ATTRIBUTE = "if1997.principal";

	static final String ROOM_ATTRIBUTE = "if1997.roomId";
	private final SessionAccess jwtService;
	private final RoomAccess rooms;

	public CookieJwtHandshakeInterceptor(SessionAccess jwtService, RoomAccess rooms) {
		this.rooms = rooms;
		this.jwtService = jwtService;
	}

	@Override
	public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler wsHandler, Map<String, Object> attributes) {
		Optional<SessionAccess.Connection> principal = tokenOf(request).flatMap(jwtService::verify);
		if (principal.isEmpty()) {
			response.setStatusCode(HttpStatus.UNAUTHORIZED);
			return false;
		}
		var player = principal.get().principal();
		String roomId = request instanceof ServletServerHttpRequest servlet
				? servlet.getServletRequest().getParameter("roomId") : null;
		if (roomId == null) {
			roomId = rooms.roomIdOfMember(player.identityKey()).orElse(null);
		}
		if (roomId != null) {
			if (!rooms.canSubscribe(roomId, player)) {
				response.setStatusCode(HttpStatus.FORBIDDEN);
				return false;
			}
			attributes.put(ROOM_ATTRIBUTE, roomId);
		}
		attributes.put(PRINCIPAL_ATTRIBUTE, player);
		attributes.put(SessionAccess.Connection.class.getName(), principal.get());
		return true;
	}

	@Override
	public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
			WebSocketHandler wsHandler, Exception exception) {
	}

	private Optional<String> tokenOf(ServerHttpRequest request) {
		if (!(request instanceof ServletServerHttpRequest servletRequest)) {
			return Optional.empty();
		}
		Cookie[] cookies = servletRequest.getServletRequest().getCookies();
		if (cookies == null) {
			return Optional.empty();
		}
		return Arrays.stream(cookies)
				.filter(cookie -> jwtService.cookieName().equals(cookie.getName()))
				.map(Cookie::getValue)
				.findFirst();
	}
}
