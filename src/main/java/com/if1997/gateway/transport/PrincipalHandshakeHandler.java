package com.if1997.gateway.transport;

import java.util.Map;

import org.springframework.http.server.ServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.support.DefaultHandshakeHandler;

import com.if1997.contract.model.Principal;

/** 핸드셰이크 인터셉터가 넣어 둔 Principal을 STOMP 세션의 사용자(GatewayUser)로 만든다. */
public class PrincipalHandshakeHandler extends DefaultHandshakeHandler {

	@Override
	protected java.security.Principal determineUser(ServerHttpRequest request, WebSocketHandler wsHandler,
			Map<String, Object> attributes) {
		Object principal = attributes.get(CookieJwtHandshakeInterceptor.PRINCIPAL_ATTRIBUTE);
		if (principal instanceof Principal found) {
			return new GatewayUser(found, (String) attributes.get(CookieJwtHandshakeInterceptor.ROOM_ATTRIBUTE));
		}
		return null;
	}
}
