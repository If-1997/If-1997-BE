package com.if1997.domain.game.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.ledger.service.LedgerPhaseListener;
import com.if1997.domain.market.service.MarketPhaseListener;
import com.if1997.domain.ranking.service.RankingService;
import com.if1997.domain.result.persistence.ResultPersistenceListener;
import com.if1997.domain.room.dto.event.RoomClosedPayload;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomPresenceListener;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomStatus;
import com.if1997.global.exception.ApiException;

/**
 * 가짜(Recording) 리스너 대신 실제 Spring 빈 4개(6·8·9·10a)를 그대로 끼워서 게임 루프를 10턴 끝까지 돌리고,
 * 실제 DB(H2, test 프로파일)에 결과가 남는지 확인한다. {@link GameLoopFixture}류의 다른 테스트들은 호출
 * 순서만 가짜 리스너로 확인하는데, 10a는 그 순서(6→8→9→10a)와 {@code MarketView.seed()}의
 * {@code isEnded()} 가드에 실제로 기대어 동작하므로, 운영과 같은 리스너 조합으로 끝까지 가 봐야 그 의존이
 * 실제로도 성립하는지 알 수 있다 — 단위 테스트(ResultPersistenceListenerTest)와 DB 테스트
 * (JpaGameRecordWriterTest)만으로는 이 "조립이 맞는지" 자체를 확인하지 못한다(리뷰에서 지적됨).
 *
 * <p>게임 루프(4)의 실제 Spring 빈은 운영용 비동기 타이머(ExecutorGameTimer)와 시스템 시계를 쓰므로 그대로
 * 쓰면 10턴(90초×10)을 실제로 기다려야 한다 — 그래서 이 테스트만 {@link ManualGameTimer}로 직접 돌리는
 * {@link GameLoopService} 인스턴스를 하나 더 만든다(운영 빈과는 별개). 방·레지스트리·리스너 4개는 전부
 * Spring이 실제로 조립해 준 빈을 그대로 쓴다.
 */
@SpringBootTest
@ActiveProfiles("test")
class GameLoopResultPersistenceTest {

	@Autowired
	private RoomRegistry roomRegistry;
	@Autowired
	private RoomService roomService;
	@Autowired
	private GameRegistry gameRegistry;
	@Autowired
	private RoomBroadcaster roomBroadcaster;
	@Autowired
	private MarketPhaseListener marketPhaseListener;
	@Autowired
	private LedgerPhaseListener ledgerPhaseListener;
	@Autowired
	private RankingService rankingService;
	@Autowired
	private ResultPersistenceListener resultPersistenceListener;
	@Autowired
	private GameLoopProperties properties;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	/**
	 * 손님 Principal.id()는 실제로는 guestId(UUID) 문자열이어야 한다({@link Principal} 주석 참고) — 이
	 * 테스트는 진짜 JpaGameRecordWriter까지 거치므로(UUID.fromString으로 파싱), "p0" 같은 임의 문자열을
	 * 쓰는 다른 테스트 픽스처들과 달리 실제 UUID를 써야 한다.
	 */
	private static Principal guest(String nickname) {
		return new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(), nickname);
	}

	@Test
	@DisplayName("리스너 4개로 함께 하기 10명 10턴을 마치면 게임과 참가자 기록을 저장한다")
	void persistsMultiplayerGameAfterTenTurns() {
		MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
		ManualGameTimer timer = new ManualGameTimer(clock);
		List<PhaseListener> realListeners =
				List.of(marketPhaseListener, ledgerPhaseListener, rankingService, resultPersistenceListener);
		GameLoopService service = new GameLoopService(roomRegistry, roomService, gameRegistry, roomBroadcaster,
				realListeners, timer, clock, properties);

		jdbcTemplate.update("INSERT INTO users (id, nickname, nickname_key, created_at) VALUES (?, ?, ?, ?)",
				750078L, "p0", "p0", clock.instant().atOffset(ZoneOffset.UTC));
		String nickname = "가나다라마바사아자차카타";
		Principal host = new Principal(PrincipalType.USER, "750078", nickname);
		var presence = new RoomPresenceListener(roomRegistry, roomBroadcaster, new SimpleMeterRegistry());
		Room room = roomService.createRoom(host, GameMode.MULTI, 10);
		presence.onConnected(host, room.roomId());
		roomService.setReady(host, room.roomId(), room.seatOf(host).orElseThrow().readyRequestId(), true);
		for (int i = 1; i < 10; i++) {
			Principal player = guest(nickname);
			roomService.joinByInviteCode(player, room.inviteCode());
			presence.onConnected(player, room.roomId());
			roomService.setReady(player, room.roomId(), room.seatOf(player).orElseThrow().readyRequestId(), true);
		}
		String gameId = service.start(host, room.roomId());

		timer.advance(Duration.ofHours(1));

		assertThat(room.status()).isEqualTo(RoomStatus.FINISHED);
		assertThat(roomRegistry.findById(room.roomId())).isEmpty();
		assertThat(gameRegistry.findById(gameId)).isEmpty();
		UUID id = UUID.fromString(gameId);
		// 10a의 실제 DB 쓰기는 전용 스레드풀로 넘어가 비동기로 끝난다 — 행이 보일 때까지 짧게 기다린다.
		Map<String, Object> game = awaitResult(() -> jdbcTemplate.queryForMap("SELECT * FROM games WHERE id = ?", id));
		assertThat(game.get("STATUS")).isEqualTo("FINISHED");
		assertThat(game.get("MODE")).isEqualTo("MULTI");
		assertThat(game.get("SEED")).isNotNull();
		assertThat(game.get("STARTED_AT")).isNotNull();
		assertThat(game.get("FINISHED_AT")).isNotNull();

		Integer playerCount = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM game_players WHERE game_id = ?", Integer.class, id);
		assertThat(playerCount).isEqualTo(10);
		assertThat(jdbcTemplate.queryForObject("SELECT nickname FROM game_players WHERE game_id = ? AND seat = 9",
				String.class, id)).isEqualTo(nickname + "#10");

		// 이 테스트는 주문(8)을 호출하지 않으므로 거래는 없다 — 거래가 0건이어도 games/game_players는 남아야 한다.
		Integer tradeCount =
				jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trades WHERE game_id = ?", Integer.class, id);
		assertThat(tradeCount).isZero();
	}

	@Test
	@DisplayName("함께 하기 주차 처리 실패가 계속되면 방을 닫고 games에만 ABORTED를 남긴다")
	void savesOnlyAbortedGameAfterMultiPlaybackFailure() {
		var fixture = new GameLoopFixture();
		var failing = new RecordingPhaseListener.Ledger(fixture.calls) {
			@Override
			public void onPlaybackTick(RoomContext room, int turn, int week) {
				super.onPlaybackTick(room, turn, week);
				throw new IllegalStateException("persistent failure");
			}
		};
		var loop = new GameLoopService(fixture.roomRegistry, fixture.roomService, fixture.gameRegistry,
				fixture.broadcaster, List.of(marketPhaseListener, failing, rankingService, resultPersistenceListener),
				fixture.timer, fixture.clock, properties);
		fixture.closeListeners.set(0, loop);
		Principal host = new Principal(PrincipalType.USER, "1", "방장");
		Room room = fixture.roomService.createRoom(host, GameMode.MULTI, 4);
		fixture.roomService.joinByInviteCode(guest("참가자"), room.inviteCode());
		GameLoopFixture.readyAll(room);
		String gameId = loop.start(host, room.roomId());
		fixture.timer.advance(Duration.ofMinutes(2));

		assertThat(fixture.calls.stream().filter(c -> c.startsWith("8:tick:")).toList())
				.containsExactly("8:tick:1:1", "8:tick:1:1", "8:tick:1:1", "8:tick:1:1");
		assertThat(fixture.sent("ROOM_CLOSED")).extracting(event -> event.payload())
				.containsExactly(new RoomClosedPayload(RoomClosedPayload.Reason.PLAYBACK_FAILED));
		assertThat(fixture.roomRegistry.findById(room.roomId())).isEmpty();
		assertThat(fixture.gameRegistry.findById(gameId)).isEmpty();
		assertThat(fixture.timer.pending()).isEmpty();
		UUID id = UUID.fromString(gameId);
		Map<String, Object> game = awaitResult(() -> jdbcTemplate.queryForMap(
				"SELECT status, mode FROM games WHERE id = ?", id));
		assertThat(game).containsEntry("STATUS", "ABORTED").containsEntry("MODE", "MULTI");
		assertThat(jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM game_players WHERE game_id = ?", Integer.class, id)).isZero();
	}

	/** games 행이 resultSaveExecutor(비동기)로 올라올 때까지 최대 2초, 20ms 간격으로 기다린다. */
	private static <T> T awaitResult(Supplier<T> query) {
		long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
		while (true) {
			try {
				return query.get();
			} catch (EmptyResultDataAccessException e) {
				if (System.nanoTime() > deadline) {
					throw e;
				}
				try {
					Thread.sleep(20);
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ie);
				}
			}
		}
	}

	@Test
	@DisplayName("시장과 장부가 준비된 뒤 순위 초기화가 실패하면 실제 두 모듈의 상태를 정리한다")
	void releasesRealMarketAndLedgerAfterStartFailure() {
		var clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
		var failing = new RecordingPhaseListener.Ranking(new java.util.ArrayList<>()) {
			@Override
			public void onGameStart(RoomContext room, String gameId) {
				assertThat(marketPhaseListener.snapshotFor(room.roomId(), 0)).isNotNull();
				assertThat(ledgerPhaseListener.snapshotFor(room.roomId(), 0)).isNotNull();
				throw new IllegalStateException("순위 초기화 실패");
			}
		};
		var loop = new GameLoopService(roomRegistry, roomService, gameRegistry, roomBroadcaster,
				List.of(marketPhaseListener, ledgerPhaseListener, failing, resultPersistenceListener),
				new ManualGameTimer(clock), clock, properties);
		Principal player = guest("초기화");
		Room room = roomService.createRoom(player, GameMode.SINGLE);
		assertThatThrownBy(() -> loop.start(player, room.roomId())).isInstanceOf(ApiException.class);
		assertThat(room.status()).isEqualTo(RoomStatus.LOBBY);
		assertThat(gameRegistry.gameIdOfRoom(room.roomId())).isEmpty();
		assertThat(marketPhaseListener.snapshotFor(room.roomId(), 0)).isNull();
		assertThat(ledgerPhaseListener.snapshotFor(room.roomId(), 0)).isNull();
	}
}
