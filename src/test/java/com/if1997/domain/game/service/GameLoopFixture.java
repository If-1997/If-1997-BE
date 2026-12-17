package com.if1997.domain.game.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;

/** 게임 루프 테스트의 공통 준비물. 시계와 타이머는 테스트가 직접 돌린다. */
public class GameLoopFixture {

	static final Instant NOW = Instant.parse("2026-12-12T06:00:00Z");
	static final Duration NEWS = Duration.ofSeconds(15);
	static final Duration TRADING = Duration.ofSeconds(50);
	static final Duration PLAYBACK = Duration.ofSeconds(25);
	static final GameLoopProperties PROPERTIES = new GameLoopProperties(NEWS, TRADING, PLAYBACK);

	final MutableClock clock = new MutableClock(NOW);
	final ManualGameTimer timer = new ManualGameTimer(clock);
	final RoomRegistry roomRegistry = new RoomRegistry();
	final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	final RoomService roomService;
	final GameRegistry gameRegistry = new GameRegistry();
	/** 리스너가 불린 순서. 여러 스레드에서 쌓일 수 있다. */
	final List<String> calls = Collections.synchronizedList(new ArrayList<>());
	public final GameLoopService service;
	/** RoomService가 방을 정리할 때 부를 대상. 운영처럼 게임 루프를 넣는다. */
	final List<RoomCloseListener> closeListeners = new ArrayList<>();

	public GameLoopFixture() {
		this(null);
	}

	/** broadcaster가 null이면 이벤트를 쌓기만 하는 가짜를 쓴다. */
	GameLoopFixture(RoomBroadcaster gameBroadcaster) {
		this.roomService = new RoomService(roomRegistry, new RandomInviteCodeGenerator(), broadcaster, clock,
				() -> List.copyOf(closeListeners));
		List<PhaseListener> shuffled = List.of(
				new RecordingPhaseListener.ResultStore(calls),
				new RecordingPhaseListener.Ranking(calls),
				new RecordingPhaseListener.Market(calls),
				new RecordingPhaseListener.Ledger(calls));
		this.service = new GameLoopService(roomRegistry, roomService, gameRegistry,
				gameBroadcaster == null ? broadcaster : gameBroadcaster, shuffled, timer, clock, PROPERTIES);
		closeListeners.add(service);
	}

	public static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	public static Principal host() {
		return new Principal(PrincipalType.USER, "1", "방장");
	}

	/** 회원 방장은 0번, 손님은 1번부터 앉힌다. */
	public Room multiRoom(int players) {
		Room room = roomService.createRoom(host(), GameMode.MULTI, Math.max(players, 2));
		for (int i = 1; i < players; i++) {
			roomService.joinByInviteCode(guest(String.valueOf(i)), room.inviteCode());
		}
		readyAll(room);
		return room;
	}

	static void readyAll(Room room) {
		room.withLock(() -> {
			room.seats().forEach(seat -> {
				seat.markConnected(true);
				seat.setLobbyReady(seat.readyRequestId(), true);
			});
			return null;
		});
	}

	Room singleRoom() {
		return roomService.createRoom(guest("0"), GameMode.SINGLE);
	}

	/** 회원 방장이 시작한 같이 하기 게임의 gameId. */
	String startMulti(int players) {
		Room room = multiRoom(players);
		return service.start(host(), room.roomId());
	}

	GameLoopState state(String gameId) {
		GameRegistry.ActiveGame game = gameRegistry.findById(gameId).orElseThrow();
		return game.room().withLock(() -> game.state());
	}

	Room roomOf(String gameId) {
		return roomRegistry.findById(gameRegistry.findById(gameId).orElseThrow().room().roomId()).orElseThrow();
	}

	List<Sent> sent(String type) {
		return broadcaster.sent().stream().filter(sent -> type.equals(sent.type())).toList();
	}

	void ready(String gameId, int seat, String requestId, boolean ready) {
		Principal player = roomOf(gameId).seats().get(seat).principal();
		service.ready(player, gameId, requestId, state(gameId).turn(), ready);
	}

	public void finishNews() {
		timer.advance(NEWS);
	}
}
