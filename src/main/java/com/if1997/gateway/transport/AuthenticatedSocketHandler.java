package com.if1997.gateway.transport;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import com.if1997.contract.auth.SessionAccess;

/** 방에서 퇴장시키지 않고 해당 로그인으로 열린 소켓만 닫는다. */
final class AuthenticatedSocketHandler extends WebSocketHandlerDecorator {
	private static final Logger log = LoggerFactory.getLogger(AuthenticatedSocketHandler.class);
	private final SessionAccess jwt;

	AuthenticatedSocketHandler(WebSocketHandler delegate, SessionAccess jwt) {
		super(delegate);
		this.jwt = jwt;
	}

	private SessionAccess.Connection login(WebSocketSession socket) {
		return (SessionAccess.Connection) socket.getAttributes().get(SessionAccess.Connection.class.getName());
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession socket) throws Exception {
		SessionAccess.Connection session = login(socket);
		if (session == null || !jwt.attach(session, socket.getId(), () -> close(socket))) {
			close(socket);
			return;
		}
		try {
			super.afterConnectionEstablished(socket);
		} catch (Exception e) {
			jwt.detach(session, socket.getId());
			throw e;
		}
	}

	@Override
	public void handleMessage(WebSocketSession socket, WebSocketMessage<?> message) throws Exception {
		SessionAccess.Connection session = login(socket);
		if (session == null || !jwt.active(session)) {
			close(socket);
			return;
		}
		super.handleMessage(socket, message);
	}

	@Override
	public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) throws Exception {
		SessionAccess.Connection session = login(socket);
		if (session != null) {
			jwt.detach(session, socket.getId());
		}
		super.afterConnectionClosed(socket, status);
	}

	private static void close(WebSocketSession socket) {
		try {
			socket.close(CloseStatus.POLICY_VIOLATION);
		} catch (IOException | RuntimeException e) {
			log.warn("인증 종료 후 소켓을 닫지 못했습니다. {}", e.getClass().getSimpleName());
		}
	}
}
