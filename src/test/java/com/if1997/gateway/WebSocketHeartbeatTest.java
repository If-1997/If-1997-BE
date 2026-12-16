package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/** 실제 서버에 연결해서, 서버가 CONNECTED 응답으로 알려 주는 하트비트가 10초인지 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketHeartbeatTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Test
	@DisplayName("연결하면 서버가 하트비트 10초를 알려 준다")
	void connect_announcesTenSecondHeartbeat_whenConnected() throws Exception {
		ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
		scheduler.setPoolSize(1);
		scheduler.initialize();
		try {
			WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
			client.setTaskScheduler(scheduler);
			client.setDefaultHeartbeat(new long[] { 10_000, 10_000 });
			Principal guest = new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), "손님");
			WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
			headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(guest));
			CompletableFuture<long[]> announced = new CompletableFuture<>();

			StompSession session = client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
					new StompSessionHandlerAdapter() {
						@Override
						public void afterConnected(StompSession connectedSession, StompHeaders connectedHeaders) {
							announced.complete(connectedHeaders.getHeartbeat());
						}
					}).get(5, TimeUnit.SECONDS);

			assertThat(announced.get(5, TimeUnit.SECONDS)).containsExactly(10_000L, 10_000L);
			session.disconnect();
		} finally {
			scheduler.shutdown();
		}
	}
}
