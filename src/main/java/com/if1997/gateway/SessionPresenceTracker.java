package com.if1997.gateway;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import com.if1997.contract.SessionPresenceListener;
import com.if1997.contract.model.Principal;

/**
 * 세션이 열리고 닫히는 것을 사람 기준으로 세어, 첫 세션과 마지막 세션일 때만 SessionPresenceListener에 알린다 (F2-3).
 * 연결이 끊기는 것은 클라이언트가 닫았을 때뿐 아니라, 하트비트를 놓쳐 서버가 닫았을 때도 같은 이벤트로 온다.
 * 같은 세션의 닫힘 이벤트가 두 번 와도 한 번만 센다.
 * 이 클래스는 Seat.connected를 바꾸지 않는다. 그건 알림을 받는 방 모듈이 한다.
 */
@Component
public class SessionPresenceTracker {

	private static final Logger log = LoggerFactory.getLogger(SessionPresenceTracker.class);

	private final ObjectProvider<SessionPresenceListener> listeners;
	private final Map<String, String> identityKeyBySessionId = new HashMap<>();
	private final Map<String, Integer> sessionCountByIdentityKey = new HashMap<>();

	public SessionPresenceTracker(ObjectProvider<SessionPresenceListener> listeners) {
		this.listeners = listeners;
	}

	@EventListener
	public void onSessionConnected(SessionConnectedEvent event) {
		if (!(event.getUser() instanceof GatewayUser user)) {
			return;
		}
		String sessionId = SimpMessageHeaderAccessor.wrap(event.getMessage()).getSessionId();
		if (sessionId == null) {
			return;
		}
		String identityKey = user.principal().identityKey();
		synchronized (this) {
			if (identityKeyBySessionId.putIfAbsent(sessionId, identityKey) != null) {
				return;
			}
			int count = sessionCountByIdentityKey.merge(identityKey, 1, Integer::sum);
			if (count == 1) {
				notifyListeners(listener -> listener.onConnected(user.principal()), user.principal(), "연결");
			}
		}
	}

	@EventListener
	public void onSessionDisconnect(SessionDisconnectEvent event) {
		if (!(event.getUser() instanceof GatewayUser user)) {
			return;
		}
		synchronized (this) {
			String identityKey = identityKeyBySessionId.remove(event.getSessionId());
			if (identityKey == null) {
				return;
			}
			int count = sessionCountByIdentityKey.merge(identityKey, -1, Integer::sum);
			if (count <= 0) {
				sessionCountByIdentityKey.remove(identityKey);
				notifyListeners(listener -> listener.onDisconnected(user.principal()), user.principal(), "끊김");
			}
		}
	}

	private void notifyListeners(java.util.function.Consumer<SessionPresenceListener> call, Principal principal,
			String what) {
		for (SessionPresenceListener listener : listeners.orderedStream().toList()) {
			try {
				call.accept(listener);
			} catch (RuntimeException e) {
				log.warn("접속 {} 알림 처리 실패: principal={}, listener={}", what, principal.identityKey(),
						listener.getClass().getName(), e);
			}
		}
	}
}
