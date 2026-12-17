package com.if1997.gateway.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.SessionPresenceListener;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class SessionPresenceTrackerTest {

	private static final Principal ALICE = new Principal(PrincipalType.GUEST, "alice", "앨리스");
	private static final Principal BOB = new Principal(PrincipalType.GUEST, "bob", "밥");

	private final List<String> calls = new ArrayList<>();
	private final MutableClock clock = new MutableClock(Instant.parse("2026-12-14T00:00:00Z"));
	private SessionPresenceTracker tracker;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		SessionPresenceListener listener = new SessionPresenceListener() {
			@Override
			public void onConnected(Principal principal, String roomId) {
				calls.add("connected:" + principal.id());
			}

			@Override
			public void onDisconnected(Principal principal, String roomId) {
				calls.add("disconnected:" + principal.id());
			}
		};
		ObjectProvider<SessionPresenceListener> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(invocation -> Stream.of(listener));
		tracker = new SessionPresenceTracker(provider, clock, new SimpleMeterRegistry());
	}

	@Test
	@DisplayName("첫 세션이 열리면 연결을 한 번 알린다")
	void connect_notifiesConnected_whenFirstSessionOpens() {
		tracker.onSessionConnected(connected("s1", ALICE));

		assertThat(calls).containsExactly("connected:alice");
	}

	@Test
	@DisplayName("같은 사람의 두 번째 세션은 연결을 다시 알리지 않는다")
	void connect_doesNotNotify_whenSecondSessionOpens() {
		tracker.onSessionConnected(connected("s1", ALICE));
		tracker.onSessionConnected(connected("s2", ALICE));

		assertThat(calls).containsExactly("connected:alice");
	}

	@Test
	@DisplayName("세션이 둘일 때 하나가 닫혀도 끊김을 알리지 않는다")
	void disconnect_doesNotNotify_whenAnotherSessionRemains() {
		tracker.onSessionConnected(connected("s1", ALICE));
		tracker.onSessionConnected(connected("s2", ALICE));

		tracker.onSessionDisconnect(disconnected("s1", ALICE));

		assertThat(calls).containsExactly("connected:alice");
	}

	@Test
	@DisplayName("마지막 세션이 닫히면 끊김을 한 번 알린다")
	void disconnect_notifiesDisconnected_whenLastSessionCloses() {
		tracker.onSessionConnected(connected("s1", ALICE));
		tracker.onSessionConnected(connected("s2", ALICE));

		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		tracker.onSessionDisconnect(disconnected("s2", ALICE));

		assertThat(calls).containsExactly("connected:alice", "disconnected:alice");
	}

	@Test
	@DisplayName("같은 세션의 닫힘 이벤트가 두 번 와도 한 번만 센다")
	void disconnect_notifiesOnce_whenSameSessionClosesTwice() {
		tracker.onSessionConnected(connected("s1", ALICE));

		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		tracker.onSessionDisconnect(disconnected("s1", ALICE));

		assertThat(calls).containsExactly("connected:alice", "disconnected:alice");
	}

	@Test
	@DisplayName("다시 연결하면 연결을 또 알린다")
	void connect_notifiesAgain_whenPersonReconnectsAfterDisconnect() {
		tracker.onSessionConnected(connected("s1", ALICE));
		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		tracker.onSessionConnected(connected("s2", ALICE));

		assertThat(calls).containsExactly("connected:alice", "disconnected:alice", "connected:alice");
	}

	@Test
	@DisplayName("사람마다 따로 센다")
	void disconnect_countsPerPerson_whenDifferentPeopleConnect() {
		tracker.onSessionConnected(connected("s1", ALICE));
		tracker.onSessionConnected(connected("s2", BOB));

		tracker.onSessionDisconnect(disconnected("s1", ALICE));

		assertThat(calls).containsExactly("connected:alice", "connected:bob", "disconnected:alice");
	}

	@Test
	@DisplayName("닫힘이 연결보다 먼저 처리돼도 닫힌 세션을 열린 것으로 세지 않는다")
	void connect_isIgnored_whenSessionAlreadyClosed() {
		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		tracker.onSessionConnected(connected("s1", ALICE));

		assertThat(calls).isEmpty();
	}

	@Test
	@DisplayName("닫힘이 먼저 처리된 세션이 있어도 그 사람의 다음 연결과 끊김은 정상으로 알린다")
	void connect_notifiesNormally_afterSessionClosedBeforeConnected() {
		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		tracker.onSessionConnected(connected("s1", ALICE));

		tracker.onSessionConnected(connected("s2", ALICE));
		tracker.onSessionDisconnect(disconnected("s2", ALICE));

		assertThat(calls).containsExactly("connected:alice", "disconnected:alice");
	}

	@Test
	@DisplayName("먼저 닫힌 세션의 기록은 정해진 시간이 지나면 지운다")
	void connect_isCounted_whenEarlyCloseRecordHasExpired() {
		tracker.onSessionDisconnect(disconnected("s1", ALICE));
		clock.advance(SessionPresenceTracker.EARLY_CLOSE_MEMORY.plusSeconds(1));

		tracker.onSessionConnected(connected("s1", ALICE));

		assertThat(calls).containsExactly("connected:alice");
	}

	@Test
	@DisplayName("인증된 사용자가 없는 이벤트는 무시한다")
	void events_areIgnored_whenUserIsNotGatewayUser() {
		Message<byte[]> message = message(StompCommand.CONNECTED, "s1");
		tracker.onSessionConnected(new SessionConnectedEvent(this, message, () -> "other"));
		tracker.onSessionDisconnect(
				new SessionDisconnectEvent(this, message, "s1", CloseStatus.NORMAL, () -> "other"));

		assertThat(calls).isEmpty();
	}

	@Test
	@DisplayName("리스너가 예외를 던져도 추적은 계속된다")
	@SuppressWarnings("unchecked")
	void connect_keepsTracking_whenListenerThrows() {
		SessionPresenceListener failing = new SessionPresenceListener() {
			@Override
			public void onConnected(Principal principal, String roomId) {
				throw new IllegalStateException("boom");
			}

			@Override
			public void onDisconnected(Principal principal, String roomId) {
				calls.add("disconnected:" + principal.id());
			}
		};
		ObjectProvider<SessionPresenceListener> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(invocation -> Stream.of(failing));
		SessionPresenceTracker failingTracker = new SessionPresenceTracker(provider, clock, new SimpleMeterRegistry());

		failingTracker.onSessionConnected(connected("s1", ALICE));
		failingTracker.onSessionDisconnect(disconnected("s1", ALICE));

		assertThat(calls).containsExactly("disconnected:alice");
	}

	@Test
	@DisplayName("같은 사람의 끊김과 재접속이 동시에 처리돼도, 알림 순서가 뒤바뀌지 않는다")
	@SuppressWarnings("unchecked")
	void sameIdentitysDisconnectAndReconnectAreNotReorderedWhenProcessedConcurrently() throws InterruptedException {
		List<String> orderedCalls = new CopyOnWriteArrayList<>();
		CountDownLatch disconnectStarted = new CountDownLatch(1);
		CountDownLatch releaseDisconnect = new CountDownLatch(1);
		SessionPresenceListener slowOnDisconnect = new SessionPresenceListener() {
			@Override
			public void onConnected(Principal principal, String roomId) {
				orderedCalls.add("connected:" + principal.id());
			}

			@Override
			public void onDisconnected(Principal principal, String roomId) {
				orderedCalls.add("disconnected:" + principal.id());
				disconnectStarted.countDown();
				try {
					// 리스너가 방 락을 잡거나 방송을 보내는 등 느린 일을 하는 상황을 흉내 낸다.
					releaseDisconnect.await(5, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		};
		ObjectProvider<SessionPresenceListener> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(invocation -> Stream.of(slowOnDisconnect));
		SessionPresenceTracker raceTracker = new SessionPresenceTracker(provider, clock, new SimpleMeterRegistry());
		raceTracker.onSessionConnected(connected("s1", ALICE));
		orderedCalls.clear(); // 위 첫 연결 자체의 알림은 경합과 무관하니 치운다.

		Thread disconnectThread = new Thread(() -> raceTracker.onSessionDisconnect(disconnected("s1", ALICE)));
		disconnectThread.start();
		assertThat(disconnectStarted.await(5, TimeUnit.SECONDS)).isTrue();

		Thread reconnectThread = new Thread(() -> raceTracker.onSessionConnected(connected("s2", ALICE)));
		reconnectThread.start();
		// 재접속 스레드가 같은 사람의 락에 막혀 아직 알리지 못했는지 확인한다.
		Thread.sleep(200);
		assertThat(orderedCalls).containsExactly("disconnected:alice");

		releaseDisconnect.countDown();
		disconnectThread.join(5000);
		reconnectThread.join(5000);

		assertThat(orderedCalls).containsExactly("disconnected:alice", "connected:alice");
	}

	private SessionConnectedEvent connected(String sessionId, Principal principal) {
		return new SessionConnectedEvent(this, message(StompCommand.CONNECTED, sessionId), new GatewayUser(principal, "room-1"));
	}

	private SessionDisconnectEvent disconnected(String sessionId, Principal principal) {
		return new SessionDisconnectEvent(this, message(StompCommand.DISCONNECT, sessionId), sessionId,
				CloseStatus.NORMAL, new GatewayUser(principal, "room-1"));
	}

	private static Message<byte[]> message(StompCommand command, String sessionId) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
		accessor.setSessionId(sessionId);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}

	/** 시간을 직접 앞으로 보낼 수 있는 시계. */
	private static final class MutableClock extends Clock {

		private Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
