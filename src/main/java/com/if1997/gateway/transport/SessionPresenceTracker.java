package com.if1997.gateway.transport;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import io.micrometer.core.instrument.MeterRegistry;

import com.if1997.contract.event.SessionPresenceListener;
import com.if1997.contract.model.Principal;

/**
 * 세션이 열리고 닫히는 것을 방과 사람별로 세어, 첫 세션과 마지막 세션일 때만 SessionPresenceListener에 알린다 (F2-3).
 * 연결이 끊기는 것은 클라이언트가 닫았을 때뿐 아니라, 하트비트를 놓쳐 서버가 닫았을 때도 같은 이벤트로 온다.
 * 같은 세션의 닫힘 이벤트가 두 번 와도 한 번만 센다.
 *
 * 연결 이벤트(SessionConnectedEvent)와 닫힘 이벤트(SessionDisconnectEvent)는 서로 다른 스레드에서 발행되어
 * 순서가 보장되지 않는다. 닫힘이 먼저 처리되면 그 세션을 잠깐 기억해 두었다가, 뒤늦게 온 연결 이벤트를 무시한다.
 * 그렇게 하지 않으면 이미 닫힌 세션이 열린 것으로 세어져, 그 사람은 끊김 알림을 다시 받지 못하고 계속 접속 중으로 남는다.
 *
 * 세션 수를 세는 것은 전역으로 짧게 잠그지만, 리스너를 부르는 것은 사람마다 고정된 락 하나로 따로
 * 보호한다(리뷰에서 지적됨) — 그래서 리스너가 방 락을 잡거나 방송을 보내는 등 오래 걸리는 일을 해도
 * 다른 사람의 접속·해제 처리를 막지 않으면서도, 같은 사람의 onConnected/onDisconnected 순서는
 * "세기"와 "알리기"를 한 덩어리로 묶어서 그대로 지킨다. 락은 identityKey별로 매번 새로 만드는 대신
 * 고정된 개수로 미리 만들어 해시로 나눠 쓴다(striped lock) — 손님은 접속할 때마다 새 UUID를 받으므로,
 * 사람별로 맵에 락을 쌓으면 서버가 떠 있는 동안 영원히 늘어난다(리뷰에서 지적됨). 서로 다른 사람이
 * 가끔 같은 락을 나눠 쓰게 돼 드물게 불필요하게 순서를 기다릴 수 있지만, 정확성에는 영향이 없다.
 *
 * 이 클래스는 Seat.connected를 바꾸지 않는다. 그건 알림을 받는 방 모듈이 한다.
 */
@Component
public class SessionPresenceTracker {

	private static final Logger log = LoggerFactory.getLogger(SessionPresenceTracker.class);

	/**
	 * 먼저 닫힌 세션을 기억해 두는 시간. 두 이벤트가 처리되는 시간 차이는 이보다 훨씬 짧다.
	 * 연결 이벤트가 오지 않은 채 닫힌 세션(STOMP 연결 전에 끊긴 경우)도 기억하므로, 이 시간이 지나면 지워 쌓이지 않게 한다.
	 */
	static final Duration EARLY_CLOSE_MEMORY = Duration.ofMinutes(1);
	/** identityKey를 해시로 나눠 담을 고정 락 개수. 사람 수만큼 느는 맵이 아니라 이 개수만큼만 만든다. */
	static final int LOCK_STRIPE_COUNT = 64;

	private final ObjectProvider<SessionPresenceListener> listeners;
	private final Clock clock;
	private final Map<String, String> identityKeyBySessionId = new HashMap<>();
	private final Map<String, Integer> sessionCountByIdentityKey = new HashMap<>();
	/** 닫힘 이벤트가 연결 이벤트보다 먼저 온 세션과 그 시각. 넣은 순서대로 두어 오래된 것부터 지운다. */
	private final Map<String, Instant> earlyClosedAtBySessionId = new LinkedHashMap<>();
	private final Lock[] identityLockStripes = new Lock[LOCK_STRIPE_COUNT];
	private final MeterRegistry registry;

	public SessionPresenceTracker(ObjectProvider<SessionPresenceListener> listeners, Clock clock,
			MeterRegistry registry) {
		this.listeners = listeners;
		this.clock = clock;
		this.registry = registry;
		for (int i = 0; i < identityLockStripes.length; i++) {
			identityLockStripes[i] = new ReentrantLock();
		}
		// identityKeyBySessionId는 synchronized(this) 블록 안에서만 바뀌는 일반 HashMap이라,
		// 샘플링 함수도 같은 모니터를 타야 임의의 스레드에서 호출돼도 안전하다 (F15-2).
		registry.gauge("gateway.ws.sessions", this, tracker -> {
			synchronized (tracker) {
				return tracker.identityKeyBySessionId.size();
			}
		});
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		// 지금 SessionPresenceListener 구현은 RoomPresenceListener·GameLoopPresenceListener 둘뿐이다
		// (ObjectProvider는 순환 의존을 피하려고 일부러 지연 해석이라, 여기서 미리 꺼내 쓰지 않고
		// 클래스 이름을 직접 적는다 — 리스너가 새로 늘면 이 목록도 같이 늘려야 한다).
		for (String listenerName : List.of("RoomPresenceListener", "GameLoopPresenceListener")) {
			for (String what : List.of("연결", "끊김")) {
				registry.counter("notification.send.failed", "source", "session_presence", "what", what,
						"listener", listenerName);
			}
		}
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
		String identityKey = user.getName();
		Lock identityLock = lockFor(identityKey);
		identityLock.lock();
		try {
			boolean firstSession;
			synchronized (this) {
				forgetExpiredEarlyCloses(clock.instant());
				if (earlyClosedAtBySessionId.remove(sessionId) != null) {
					return;
				}
				if (identityKeyBySessionId.putIfAbsent(sessionId, identityKey) != null) {
					return;
				}
				int count = sessionCountByIdentityKey.merge(identityKey, 1, Integer::sum);
				firstSession = count == 1;
			}
			if (firstSession) {
				notifyListeners(listener -> listener.onConnected(user.principal(), user.roomId()), user.principal(), "연결");
			}
		} finally {
			identityLock.unlock();
		}
	}

	@EventListener
	public void onSessionDisconnect(SessionDisconnectEvent event) {
		if (!(event.getUser() instanceof GatewayUser user)) {
			return;
		}
		String identityKey = user.getName();
		Lock identityLock = lockFor(identityKey);
		identityLock.lock();
		try {
			boolean lastSession;
			synchronized (this) {
				Instant now = clock.instant();
				forgetExpiredEarlyCloses(now);
				String removedIdentityKey = identityKeyBySessionId.remove(event.getSessionId());
				if (removedIdentityKey == null) {
					earlyClosedAtBySessionId.putIfAbsent(event.getSessionId(), now);
					return;
				}
				int count = sessionCountByIdentityKey.merge(removedIdentityKey, -1, Integer::sum);
				lastSession = count <= 0;
				if (lastSession) {
					sessionCountByIdentityKey.remove(removedIdentityKey);
				}
			}
			if (lastSession) {
				notifyListeners(listener -> listener.onDisconnected(user.principal(), user.roomId()), user.principal(), "끊김");
			}
		} finally {
			identityLock.unlock();
		}
	}

	private Lock lockFor(String identityKey) {
		int index = Math.floorMod(identityKey.hashCode(), identityLockStripes.length);
		return identityLockStripes[index];
	}

	/** 오래된 것부터 지운다. 넣은 순서대로 쌓이므로 아직 지나지 않은 것을 만나면 멈춘다. */
	private void forgetExpiredEarlyCloses(Instant now) {
		Iterator<Instant> iterator = earlyClosedAtBySessionId.values().iterator();
		while (iterator.hasNext()) {
			if (iterator.next().plus(EARLY_CLOSE_MEMORY).isAfter(now)) {
				return;
			}
			iterator.remove();
		}
	}

	private void notifyListeners(java.util.function.Consumer<SessionPresenceListener> call, Principal principal,
			String what) {
		for (SessionPresenceListener listener : listeners.orderedStream().toList()) {
			try {
				call.accept(listener);
			} catch (RuntimeException e) {
				registry.counter("notification.send.failed", "source", "session_presence", "what", what,
						"listener", listener.getClass().getSimpleName()).increment();
				log.warn("접속 {} 알림 처리 실패: principal={}, listener={}", what, principal.identityKey(),
						listener.getClass().getName(), e);
			}
		}
	}
}
