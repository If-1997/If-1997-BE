package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.ExecutionException;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/** 실제 서버를 띄우고 STOMP 클라이언트로 /ws에 연결해서, 쿠키로 연결이 허용되거나 거절되는지 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketHandshakeTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	private StompSession connect(String cookieHeader) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		if (cookieHeader != null) {
			headers.add(HttpHeaders.COOKIE, cookieHeader);
		}
		return client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
				new StompSessionHandlerAdapter() {
				}).get(5, TimeUnit.SECONDS);
	}

	private String cookieOf(PrincipalType type) {
		Principal principal = new Principal(type, UUID.randomUUID().toString(), "테스터");
		return AuthCookie.NAME + "=" + jwtService.issue(principal);
	}

	@Test
	@DisplayName("손님 쿠키로 연결하면 연결된다")
	void connect_succeeds_whenGuestCookieIsValid() throws Exception {
		StompSession session = connect(cookieOf(PrincipalType.GUEST));

		assertThat(session.isConnected()).isTrue();
		session.disconnect();
	}

	@Test
	@DisplayName("회원 쿠키로 연결하면 연결된다")
	void connect_succeeds_whenUserCookieIsValid() throws Exception {
		StompSession session = connect(cookieOf(PrincipalType.USER));

		assertThat(session.isConnected()).isTrue();
		session.disconnect();
	}

	@Test
	@DisplayName("쿠키가 없으면 연결이 거절된다")
	void connect_isRejected_whenCookieIsMissing() {
		assertThatThrownBy(() -> connect(null)).isInstanceOf(ExecutionException.class);
	}

	@Test
	@DisplayName("읽을 수 없는 토큰이면 연결이 거절된다")
	void connect_isRejected_whenTokenIsInvalid() {
		assertThatThrownBy(() -> connect(AuthCookie.NAME + "=not-a-jwt")).isInstanceOf(ExecutionException.class);
	}
}
