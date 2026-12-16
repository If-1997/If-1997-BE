package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.if1997.contract.event.SessionPresenceListener;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/** 실제 서버에 연결하고 끊어서, 접속 상태 알림이 사람 기준으로 한 번씩 오는지 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ WebSocketPresenceTest.RecordingConfig.class, RecordingBroadcasterConfig.class })
@ActiveProfiles("test")
class WebSocketPresenceTest {

	static class RecordingListener implements SessionPresenceListener {

		final List<String> calls = new CopyOnWriteArrayList<>();

		@Override
		public void onConnected(Principal principal, String roomId) {
			calls.add("connected:" + principal.id());
		}

		@Override
		public void onDisconnected(Principal principal, String roomId) {
			calls.add("disconnected:" + principal.id());
		}
	}

	@TestConfiguration
	static class RecordingConfig {

		@Bean
		RecordingListener recordingListener() {
			return new RecordingListener();
		}
	}

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RecordingListener listener;

	private StompSession connect(Principal principal) throws Exception {
		return connect(jwtService.issue(principal));
	}

	private StompSession connect(String token) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + token);
		return client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
				new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
	}

	@Test
	@DisplayName("로그아웃하면 해당 로그인 세션의 소켓만 모두 닫힌다")
	void logoutClosesOnlySocketsOfThatLogin() throws Exception {
		var player = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), "로그아웃");
		String token = jwtService.issue(player);
		StompSession first = connect(token);
		StompSession second = connect(token);
		StompSession other = connect(player);
		try {
			var status = org.springframework.web.client.RestClient.create()
					.post().uri("http://localhost:" + port + "/api/auth/logout")
					.header(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + token)
					.retrieve().toBodilessEntity().getStatusCode();
			assertThat(status.value()).isEqualTo(204);
			assertThat(waitUntil(() -> !first.isConnected() && !second.isConnected())).isTrue();
			assertThat(other.isConnected()).isTrue();
			assertThat(jwtService.parse(token)).isEmpty();
		} finally {
			for (var socket : List.of(first, second, other)) {
				if (socket.isConnected()) {
					socket.disconnect();
				}
			}
		}
	}

	private static boolean waitUntil(BooleanSupplier condition) throws InterruptedException {
		long deadline = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < deadline) {
			if (condition.getAsBoolean()) {
				return true;
			}
			Thread.sleep(50);
		}
		return condition.getAsBoolean();
	}

	@Test
	@DisplayName("연결하면 연결이, 끊으면 끊김이 한 번씩 알려진다")
	void presence_notifiesConnectedThenDisconnected_whenSessionOpensAndCloses() throws Exception {
		String id = UUID.randomUUID().toString();
		StompSession session = connect(new Principal(PrincipalType.GUEST, id, "손님"));
		assertThat(waitUntil(() -> listener.calls.contains("connected:" + id))).isTrue();

		session.disconnect();

		assertThat(waitUntil(() -> listener.calls.contains("disconnected:" + id))).isTrue();
		assertThat(listener.calls).filteredOn(c -> c.endsWith(id)).containsExactly("connected:" + id,
				"disconnected:" + id);
	}

	@Test
	@DisplayName("같은 사람이 두 연결을 열면 마지막 연결이 닫힐 때만 끊김이 알려진다")
	void presence_notifiesDisconnectedOnlyOnLastSession_whenPersonHasTwoSessions() throws Exception {
		String id = UUID.randomUUID().toString();
		Principal person = new Principal(PrincipalType.GUEST, id, "손님");
		StompSession first = connect(person);
		StompSession second = connect(person);
		assertThat(waitUntil(() -> listener.calls.contains("connected:" + id))).isTrue();

		first.disconnect();
		Thread.sleep(500);
		assertThat(listener.calls).doesNotContain("disconnected:" + id);

		second.disconnect();
		assertThat(waitUntil(() -> listener.calls.contains("disconnected:" + id))).isTrue();
		assertThat(listener.calls).filteredOn(c -> c.endsWith(id)).containsExactly("connected:" + id,
				"disconnected:" + id);
	}
}
