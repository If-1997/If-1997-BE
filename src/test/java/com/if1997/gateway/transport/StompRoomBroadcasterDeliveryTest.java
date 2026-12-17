package com.if1997.gateway.transport;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Map;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;

/**
 * 진짜 StompRoomBroadcaster가 보낸 이벤트가 실제 STOMP 구독자에게 도착하는지 확인한다.
 * 서버 안의 방송기는 RecordingBroadcasterConfig가 가짜로 바꿔 두므로(방 이벤트가 섞이지 않게),
 * 서버가 쓰는 SimpMessagingTemplate을 받아 진짜 방송기를 직접 만들어 쓴다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class StompRoomBroadcasterDeliveryTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RoomService roomService;

	@Autowired
	private RoomRegistry roomRegistry;

	@Autowired
	private SimpMessagingTemplate template;

	@Autowired
	private SimpUserRegistry userRegistry;

	@Autowired
	private Clock clock;

	/** 문자열을 변환 없이 그대로 보내고 받는다. */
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
		return connect(principal, "");
	}

	private StompSession connect(Principal principal, String query) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new RawTextConverter());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(principal));
		return client.connectAsync("ws://localhost:" + port + "/ws" + query, headers, new StompHeaders(),
				new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
	}

	/** 구독 요청이 서버에 등록될 때까지 기다린다. 등록 전에 보내면 이벤트가 구독자에게 가지 않기 때문이다. */
	private void awaitSubscribed(Principal principal, String destinationSuffix, String roomId) throws InterruptedException {
		long deadline = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < deadline) {
			boolean registered = !userRegistry.findSubscriptions(subscription ->
					subscription.getDestination().endsWith(destinationSuffix)
							&& subscription.getSession().getUser().getName().equals(GatewayUser.destinationName(principal.identityKey(), roomId))).isEmpty();
			if (registered) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError("구독이 서버에 등록되지 않았습니다: " + destinationSuffix);
	}

	private StompRoomBroadcaster newBroadcaster() {
		return new StompRoomBroadcaster(template, roomRegistry, clock, new SimpleMeterRegistry());
	}

	private static Principal newGuest(String nickname) {
		return new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), nickname);
	}

	@Test
	@DisplayName("방 전체 이벤트는 그 방 구독자에게만 순서대로 도착하고 다른 방에는 가지 않는다")
	void toRoom_reachesOnlySameRoomSubscribers_whenTwoRoomsAreSubscribed() throws Exception {
		Principal hostA = new Principal(PrincipalType.USER, "78010", "A방장");
		Principal hostB = new Principal(PrincipalType.USER, "78011", "B방장");
		Room roomA = roomService.createRoom(hostA, GameMode.MULTI, 4);
		Room roomB = roomService.createRoom(hostB, GameMode.MULTI, 4);
		EventCollector collectorA = new EventCollector();
		EventCollector collectorB = new EventCollector();
		StompSession sessionA = connect(hostA);
		StompSession sessionB = connect(hostB);
		sessionA.subscribe("/topic/rooms/" + roomA.roomId(), collectorA);
		sessionB.subscribe("/topic/rooms/" + roomB.roomId(), collectorB);
		awaitSubscribed(hostA, "/topic/rooms/" + roomA.roomId(), roomA.roomId());
		awaitSubscribed(hostB, "/topic/rooms/" + roomB.roomId(), roomB.roomId());
		StompRoomBroadcaster broadcaster = newBroadcaster();

		broadcaster.toRoom(roomA.roomId(), "TEST_EVENT", Map.of("hello", "world"));
		broadcaster.toRoom(roomA.roomId(), "TEST_EVENT", Map.of("hello", "again"));

		String first = collectorA.events.poll(5, TimeUnit.SECONDS);
		String second = collectorA.events.poll(5, TimeUnit.SECONDS);
		assertThat(first).contains("\"type\":\"TEST_EVENT\"", "\"roomId\":\"" + roomA.roomId() + "\"",
				"\"seq\":1", "\"serverTime\":", "\"payload\":{\"hello\":\"world\"}");
		assertThat(second).contains("\"seq\":2", "\"payload\":{\"hello\":\"again\"}");
		assertThat(collectorB.events.poll(500, TimeUnit.MILLISECONDS)).isNull();
		assertThat(broadcaster.lastSeq(roomA.roomId())).isEqualTo(2);
		sessionA.disconnect();
		sessionB.disconnect();
	}

	@Test
	@DisplayName("개인 이벤트는 그 자리의 사람에게만 도착하고 방 번호에 영향을 주지 않는다")
	void toSeat_reachesOnlyThatSeat_whenTwoPlayersAreSubscribed() throws Exception {
		Principal host = new Principal(PrincipalType.USER, "78012", "방장");
		Principal guest = newGuest("손님");
		Room room = roomService.createRoom(host, GameMode.MULTI, 4);
		roomService.joinByInviteCode(guest, room.inviteCode());
		int guestSeat = room.seatOf(guest).orElseThrow().seat();
		EventCollector hostCollector = new EventCollector();
		EventCollector guestCollector = new EventCollector();
		StompSession hostSession = connect(host);
		StompSession guestSession = connect(guest);
		hostSession.subscribe("/user/queue/events", hostCollector);
		guestSession.subscribe("/user/queue/events", guestCollector);
		awaitSubscribed(host, "/queue/events", room.roomId());
		awaitSubscribed(guest, "/queue/events", room.roomId());
		StompRoomBroadcaster broadcaster = newBroadcaster();

		broadcaster.toRoom(room.roomId(), "TEST_EVENT", Map.of("a", "b"));
		broadcaster.toSeat(room.roomId(), guestSeat, "PRIVATE_EVENT", Map.of("k", "v"));

		String received = guestCollector.events.poll(5, TimeUnit.SECONDS);
		assertThat(received).contains("\"type\":\"PRIVATE_EVENT\"", "\"roomId\":\"" + room.roomId() + "\"",
				"\"seq\":1", "\"payload\":{\"k\":\"v\"}");
		assertThat(hostCollector.events.poll(500, TimeUnit.MILLISECONDS)).isNull();
		assertThat(broadcaster.lastSeq(room.roomId())).isEqualTo(1);
		hostSession.disconnect();
		guestSession.disconnect();
	}

	@Test
	@DisplayName("같은 회원의 두 방은 개인 이벤트와 접속 상태를 분리한다")
	void isolatesRoomsForSamePlayer() throws Exception {
		var player = new Principal(PrincipalType.USER, "78018", "두모드");
		var solo = roomService.createRoom(player, GameMode.SINGLE);
		var multi = roomService.createRoom(player, GameMode.MULTI, 4);
		var first = connect(player, "?roomId=" + solo.roomId());
		var second = connect(player, "?roomId=" + multi.roomId());
		try {
			var a = new EventCollector();
			var b = new EventCollector();
			first.subscribe("/user/queue/events", a);
			second.subscribe("/user/queue/events", b);
			awaitSubscribed(player, "/queue/events", solo.roomId());
			awaitSubscribed(player, "/queue/events", multi.roomId());
			var broadcaster = newBroadcaster();
			broadcaster.toSeat(solo.roomId(), 0, "RUMOR_RECEIVED", Map.of("text", "개인"));
			broadcaster.toSeat(multi.roomId(), 0, "PORTFOLIO_UPDATED", Map.of("turn", 1));
			assertThat(a.events.poll(5, TimeUnit.SECONDS)).contains(solo.roomId());
			assertThat(b.events.poll(5, TimeUnit.SECONDS)).contains(multi.roomId());
			assertThat(a.events.poll(300, TimeUnit.MILLISECONDS)).isNull();
			assertThat(b.events.poll(300, TimeUnit.MILLISECONDS)).isNull();
			var otherTab = connect(player, "?roomId=" + multi.roomId());
			second.disconnect();
			Thread.sleep(250);
			assertThat(multi.withLock(() -> multi.seatOf(player).orElseThrow().connected())).isTrue();
			otherTab.disconnect();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
			while (multi.withLock(() -> multi.seatOf(player).orElseThrow().connected()) && System.nanoTime() < deadline) {
				Thread.sleep(20);
			}
			assertThat(multi.withLock(() -> multi.seatOf(player).orElseThrow().connected())).isFalse();
			assertThat(solo.withLock(() -> solo.seatOf(player).orElseThrow().connected())).isTrue();
			second = connect(player, "?roomId=" + multi.roomId());
			second.subscribe("/user/queue/events", b);
			awaitSubscribed(player, "/queue/events", multi.roomId());
			assertThat(multi.withLock(() -> multi.seatOf(player).orElseThrow().connected())).isTrue();
			broadcaster.toSeat(multi.roomId(), 0, "RUMOR_RECEIVED", Map.of("text", "복귀"));
			assertThat(b.events.poll(5, TimeUnit.SECONDS)).contains(multi.roomId());
			assertThat(a.events.poll(300, TimeUnit.MILLISECONDS)).isNull();
		} finally {
			first.disconnect();
			if (second.isConnected()) second.disconnect();
		}
	}
}
