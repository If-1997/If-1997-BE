package com.if1997.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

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

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.auth.security.AuthCookie;
import com.if1997.domain.auth.security.JwtService;
import com.if1997.domain.game.service.GameLoopService;
import com.if1997.domain.room.dto.event.PlayerConnectionPayload;
import com.if1997.domain.room.dto.response.RoomSnapshot;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomEvents;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.snapshot.service.GameStateService;
import com.if1997.gateway.transport.RecordingBroadcasterConfig;

/**
 * 실제 서버에 STOMP로 연결·해제해, 끊김·재접속이 진짜 RoomPresenceListener를 거쳐
 * Seat.connected와 PLAYER_CONNECTION, GET /state까지 이어지는지 확인한다 (F12-2).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RecordingBroadcasterConfig.class)
@ActiveProfiles("test")
class WebSocketPlayerConnectionTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private RoomService roomService;

	@Autowired
	private GameLoopService gameLoopService;

	@Autowired
	private GameStateService gameStateService;

	@Autowired
	private RecordingRoomBroadcaster recordingBroadcaster;

	private StompSession connect(Principal principal) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
		headers.add(HttpHeaders.COOKIE, AuthCookie.NAME + "=" + jwtService.issue(principal));
		return client.connectAsync("ws://localhost:" + port + "/ws", headers, new StompHeaders(),
				new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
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

	private static Principal newGuest(String nickname) {
		return new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), nickname);
	}

	private boolean playerConnectionSent(String roomId, boolean connected) {
		return recordingBroadcaster.sent().stream()
				.anyMatch(s -> roomId.equals(s.roomId()) && RoomEvents.PLAYER_CONNECTION.equals(s.type())
						&& s.payload().equals(new PlayerConnectionPayload(0, connected)));
	}

	@Test
	@DisplayName("세션이 끊기면 connected=false가 되고 PLAYER_CONNECTION이 방 전체에 간다")
	void disconnectMarksSeatDisconnectedAndBroadcastsPlayerConnection() throws Exception {
		Principal host = newGuest("손님");
		Room room = roomService.createRoom(host, GameMode.SINGLE);
		StompSession session = connect(host);

		session.disconnect();

		assertThat(waitUntil(() -> playerConnectionSent(room.roomId(), false))).isTrue();
	}

	@Test
	@DisplayName("다시 연결되면 connected=true로 돌아오고 PLAYER_CONNECTION이 다시 가며 GET /state도 같은 자리를 보여준다")
	void reconnectMarksSeatConnectedAndBroadcastsPlayerConnectionAgainAndStateReflectsIt() throws Exception {
		Principal host = newGuest("손님");
		Room room = roomService.createRoom(host, GameMode.SINGLE);
		String gameId = gameLoopService.start(host, room.roomId());
		StompSession first = connect(host);
		first.disconnect();
		assertThat(waitUntil(() -> playerConnectionSent(room.roomId(), false))).isTrue();

		connect(host);

		assertThat(waitUntil(() -> playerConnectionSent(room.roomId(), true))).isTrue();
		RoomSnapshot roomSnapshot = (RoomSnapshot) gameStateService.stateOf(host, gameId).room();
		assertThat(roomSnapshot.participants()).extracting(RoomSnapshot.Participant::seat,
				RoomSnapshot.Participant::connected).containsExactly(tuple(0, true));
	}

	@Test
	@DisplayName("자리가 여럿인 방에서 한 명만 끊겨도 그 자리만 바뀐다")
	void disconnectOfOneSeatDoesNotAffectOtherSeatsInTheRoom() throws Exception {
		Principal host = new Principal(PrincipalType.USER, "78030", "방장");
		Principal guest = newGuest("손님2");
		Room room = roomService.createRoom(host, GameMode.MULTI, 4);
		roomService.joinByInviteCode(guest, room.inviteCode());
		StompSession hostSession = connect(host);
		connect(guest);
		assertThat(waitUntil(() -> room.withLock(() -> room.seats().stream().allMatch(s -> s.connected())))).isTrue();
		var hostSeat = room.seatOf(host).orElseThrow();
		roomService.setReady(host, room.roomId(), hostSeat.readyRequestId(), true);
		hostSession.disconnect();

		assertThat(waitUntil(() -> playerConnectionSent(room.roomId(), false))).isTrue();
		assertThat(recordingBroadcaster.sent())
				.filteredOn(s -> room.roomId().equals(s.roomId()) && RoomEvents.PLAYER_CONNECTION.equals(s.type()))
				.extracting(Sent::payload).containsExactlyInAnyOrder(new PlayerConnectionPayload(0, true),
						new PlayerConnectionPayload(1, true), new PlayerConnectionPayload(0, false));
		assertThat(room.withLock(hostSeat::lobbyReady)).isFalse();
		assertThat(room.withLock(() -> room.seatOf(guest).orElseThrow().connected())).isTrue();
	}
}
