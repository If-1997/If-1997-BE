package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/**
 * 실제 서버에 STOMP로 연결해 채팅 입구를 확인한다 (test 프로파일, 방송기는 가짜).
 * 방 전체로 가는 CHAT은 fake 방송기가 기록하므로 그 기록으로 확인하고,
 * 보낸 사람에게 가는 ERROR는 진짜 /user/queue/events로 받아서 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketChatTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RoomService roomService;

	@Autowired
	private RecordingRoomBroadcaster recordingBroadcaster;

	/** 문자열을 변환 없이 그대로 보내고 받는다. content-type이 JSON이어도 본문은 건드리지 않는다. */
	private static class RawTextConverter implements MessageConverter {

		@Override
		public Object fromMessage(Message<?> message, Class<?> targetClass) {
			Object payload = message.getPayload();
			return payload instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : payload;
		}

		@Override
		public Message<?> toMessage(Object payload, MessageHeaders headers) {
			return MessageBuilder.createMessage(((String) payload).getBytes(StandardCharsets.UTF_8), headers);
		}
	}

	private static class EventCollector extends StompSessionHandlerAdapter {

		final BlockingQueue<String> events = new LinkedBlockingQueue<>();

		@Override
		public Type getPayloadType(StompHeaders headers) {
			return String.class;
		}

		@Override
		public void handleFrame(StompHeaders headers, Object payload) {
			events.add((String) payload);
		}
	}

	private StompSession connect(Principal principal) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new RawTextConverter());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(principal));
		return client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
				new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
	}

	private static void sendChat(StompSession session, String roomId, String json) {
		StompHeaders headers = new StompHeaders();
		headers.setDestination("/app/rooms/" + roomId + "/chat");
		headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
		session.send(headers, json);
	}

	private static Principal newGuest(String nickname) {
		return new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), nickname);
	}

	@Test
	@DisplayName("같이 하기 방의 참가자가 채팅을 보내면 방 전체에 CHAT이 나간다")
	void chat_isBroadcastToRoom_whenSenderIsSeated() throws Exception {
		Principal host = new Principal(PrincipalType.USER, "78020", "방장");
		Room room = roomService.createRoom(host, GameMode.MULTI, 4);
		StompSession session = connect(host);

		sendChat(session, room.roomId(), "{\"text\":\"안녕하세요\"}");

		long deadline = System.currentTimeMillis() + 5000;
		boolean recorded = false;
		while (System.currentTimeMillis() < deadline && !recorded) {
			recorded = recordingBroadcaster.sent().stream()
					.anyMatch(s -> room.roomId().equals(s.roomId()) && "CHAT".equals(s.type()));
			if (!recorded) {
				Thread.sleep(50);
			}
		}
		assertThat(recorded).isTrue();
	}

	@Test
	@DisplayName("거절된 채팅은 보낸 사람에게만 ERROR로 돌아오고 연결은 유지된다")
	void chat_returnsErrorEventAndKeepsConnection_whenRejected() throws Exception {
		Principal host = newGuest("방장");
		Room singleRoom = roomService.createRoom(host, GameMode.SINGLE);
		StompSession session = connect(host);
		EventCollector collector = new EventCollector();
		session.subscribe("/user/queue/events", collector);

		sendChat(session, singleRoom.roomId(), "{\"text\":\"혼자인데 채팅\"}");
		String first = collector.events.poll(5, TimeUnit.SECONDS);
		sendChat(session, singleRoom.roomId(), "{\"text\":\"한 번 더\"}");
		String second = collector.events.poll(5, TimeUnit.SECONDS);

		assertThat(first).contains("\"type\":\"ERROR\"").contains("INVALID_REQUEST")
				.contains(singleRoom.roomId());
		assertThat(second).contains("\"type\":\"ERROR\"");
		assertThat(session.isConnected()).isTrue();
	}

	@Test
	@DisplayName("참가자가 아닌 사람의 채팅은 NOT_IN_ROOM으로 거절된다")
	void chat_returnsNotInRoom_whenSenderIsNotSeated() throws Exception {
		Room room = roomService.createRoom(new Principal(PrincipalType.USER, "78021", "방장"), GameMode.MULTI, 4);
		StompSession session = connect(newGuest("낯선사람"));
		EventCollector collector = new EventCollector();
		session.subscribe("/user/queue/events", collector);

		sendChat(session, room.roomId(), "{\"text\":\"들어가도 되나요\"}");

		assertThat(collector.events.poll(5, TimeUnit.SECONDS)).contains("NOT_IN_ROOM");
	}
}
