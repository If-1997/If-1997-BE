package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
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

import com.if1997.contract.SessionPresenceListener;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

class SessionPresenceTrackerTest {

	private static final Principal ALICE = new Principal(PrincipalType.GUEST, "alice", "앨리스");
	private static final Principal BOB = new Principal(PrincipalType.GUEST, "bob", "밥");

	private final List<String> calls = new ArrayList<>();
	private SessionPresenceTracker tracker;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		SessionPresenceListener listener = new SessionPresenceListener() {
			@Override
			public void onConnected(Principal principal) {
				calls.add("connected:" + principal.id());
			}

			@Override
			public void onDisconnected(Principal principal) {
				calls.add("disconnected:" + principal.id());
			}
		};
		ObjectProvider<SessionPresenceListener> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(invocation -> Stream.of(listener));
		tracker = new SessionPresenceTracker(provider);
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
			public void onConnected(Principal principal) {
				throw new IllegalStateException("boom");
			}

			@Override
			public void onDisconnected(Principal principal) {
				calls.add("disconnected:" + principal.id());
			}
		};
		ObjectProvider<SessionPresenceListener> provider = mock(ObjectProvider.class);
		when(provider.orderedStream()).thenAnswer(invocation -> Stream.of(failing));
		SessionPresenceTracker failingTracker = new SessionPresenceTracker(provider);

		failingTracker.onSessionConnected(connected("s1", ALICE));
		failingTracker.onSessionDisconnect(disconnected("s1", ALICE));

		assertThat(calls).containsExactly("disconnected:alice");
	}

	private SessionConnectedEvent connected(String sessionId, Principal principal) {
		return new SessionConnectedEvent(this, message(StompCommand.CONNECTED, sessionId), new GatewayUser(principal));
	}

	private SessionDisconnectEvent disconnected(String sessionId, Principal principal) {
		return new SessionDisconnectEvent(this, message(StompCommand.DISCONNECT, sessionId), sessionId,
				CloseStatus.NORMAL, new GatewayUser(principal));
	}

	private static Message<byte[]> message(StompCommand command, String sessionId) {
		StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
		accessor.setSessionId(sessionId);
		return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
	}
}
