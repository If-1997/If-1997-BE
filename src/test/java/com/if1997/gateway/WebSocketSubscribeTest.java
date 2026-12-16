package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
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
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/**
 * 실제 서버에 STOMP로 연결해서, 다른 방을 구독하면 서버가 ERROR 프레임으로 돌려주는지 확인한다.
 * 자기 방 구독이 받아들여지는 경로는 SubscriptionAuthorizationInterceptorTest가 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketSubscribeTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RoomService roomService;

	/** ERROR 프레임을 받거나 연결이 끊기면 완료되는 핸들러. */
	private static class RejectionWatcher extends StompSessionHandlerAdapter {

		final CompletableFuture<String> rejected = new CompletableFuture<>();

		@Override
		public Type getPayloadType(StompHeaders headers) {
			return String.class;
		}

		@Override
		public void handleFrame(StompHeaders headers, Object payload) {
			rejected.complete("ERROR frame: " + headers.getFirst("message"));
		}

		@Override
		public void handleTransportError(StompSession session, Throwable exception) {
			rejected.complete("transport closed: " + exception.getMessage());
		}
	}

	private StompSession connect(Principal principal, RejectionWatcher watcher) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new StringMessageConverter());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(principal));
		return client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(), watcher)
				.get(5, TimeUnit.SECONDS);
	}

	private static Principal newGuest(String nickname) {
		return new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), nickname);
	}

	@Test
	@DisplayName("다른 사람의 방을 구독하면 서버가 거절한다")
	void subscribe_isRejected_whenUserIsNotSeatedInRoom() throws Exception {
		Room hostRoom = roomService.createRoom(newGuest("방장"), GameMode.SINGLE);
		RejectionWatcher watcher = new RejectionWatcher();
		StompSession session = connect(newGuest("낯선사람"), watcher);

		session.subscribe("/topic/rooms/" + hostRoom.roomId(), watcher);

		String result = watcher.rejected.get(5, TimeUnit.SECONDS);
		assertThat(result).isNotBlank();
	}

	@Test
	@DisplayName("허용 목록에 없는 목적지를 구독하면 서버가 거절한다")
	void subscribe_isRejected_whenDestinationIsNotAllowed() throws Exception {
		RejectionWatcher watcher = new RejectionWatcher();
		StompSession session = connect(newGuest("손님"), watcher);

		session.subscribe("/topic/anything", watcher);

		String result = watcher.rejected.get(5, TimeUnit.SECONDS);
		assertThat(result).isNotBlank();
	}
}
