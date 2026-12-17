package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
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

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/** 방 참가자가 자기 방 토픽으로 직접 발행해도, 같은 방 구독자에게 전달되지 않는지 실제 서버로 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketForgeryTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RoomService roomService;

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

	private static class Collector extends StompSessionHandlerAdapter {

		final BlockingQueue<String> received = new LinkedBlockingQueue<>();

		@Override
		public Type getPayloadType(StompHeaders headers) {
			return String.class;
		}

		@Override
		public void handleFrame(StompHeaders headers, Object payload) {
			received.add((String) payload);
		}
	}

	@Test
	@DisplayName("참가자가 방 토픽으로 직접 발행해도 구독자는 받지 못한다")
	void send_isNotDelivered_whenParticipantPublishesToRoomTopic() throws Exception {
		Principal host = new Principal(PrincipalType.USER, "78040", "방장");
		Room room = roomService.createRoom(host, GameMode.MULTI, 4);
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new RawTextConverter());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(host));
		StompSession session = client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
				new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
		Collector collector = new Collector();
		session.subscribe("/topic/rooms/" + room.roomId(), collector);
		Thread.sleep(300);

		StompHeaders sendHeaders = new StompHeaders();
		sendHeaders.setDestination("/topic/rooms/" + room.roomId());
		sendHeaders.setContentType(MimeTypeUtils.APPLICATION_JSON);
		session.send(sendHeaders, "{\"type\":\"FORGED\"}");

		assertThat(collector.received.poll(1500, TimeUnit.MILLISECONDS)).isNull();
	}
}
