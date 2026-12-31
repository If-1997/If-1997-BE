package com.if1997.domain.game.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.ZeroRoomSequence;
import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.game.PhaseListener;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameRules;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.room.RoomCloseListener;
import com.if1997.domain.chat.service.ChatService;
import com.if1997.domain.content.ContentService;
import com.if1997.domain.engine.ScenarioConfig;
import com.if1997.domain.engine.StockPriceEngine;
import com.if1997.domain.game.config.GameLoopProperties;
import com.if1997.domain.ledger.service.LedgerPhaseListener;
import com.if1997.domain.market.dto.response.MarketSnapshot;
import com.if1997.domain.market.service.CompanyService;
import com.if1997.domain.market.service.MarketPhaseListener;
import com.if1997.domain.ranking.controller.ResultController;
import com.if1997.domain.ranking.service.GameResultStore;
import com.if1997.domain.ranking.service.RankingService;
import com.if1997.domain.room.invite.RandomInviteCodeGenerator;
import com.if1997.domain.room.service.Room;
import com.if1997.domain.room.service.RoomRegistry;
import com.if1997.domain.room.service.RoomService;
import com.if1997.domain.room.service.RoomSnapshotPart;
import com.if1997.domain.snapshot.dto.response.GameStateResponse;
import com.if1997.domain.snapshot.service.GameStateService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 3·4·6·8·9·11의 실제 SnapshotPart를 12의 GameStateService로 조립하는 끝에서 끝 테스트 (이슈 #63).
 * 진짜 타이머는 쓰지 않고 ManualGameTimer/MutableClock으로 결정론적으로 시간을 돌린다.
 */
class SnapshotStateIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-12-14T06:00:00Z");
	private static final long FIXED_SEED = 42L;
	private static final GameLoopProperties PROPERTIES =
			new GameLoopProperties(Duration.ofSeconds(15), Duration.ofSeconds(50), Duration.ofSeconds(25));

	private final MutableClock clock = new MutableClock(NOW);
	private final ManualGameTimer timer = new ManualGameTimer(clock);
	private final RoomRegistry roomRegistry = new RoomRegistry();
	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final GameRegistry gameRegistry = new GameRegistry();
	private final List<RoomCloseListener> closeListeners = new ArrayList<>();
	private final RoomService roomService = new RoomService(roomRegistry, new RandomInviteCodeGenerator(),
			broadcaster, clock, () -> List.copyOf(closeListeners));

	private final ContentService contentService =
			new ContentService(new ObjectMapper(), new CompanyService(new ObjectMapper()));
	private final GameScriptGenerator fixedSeedGenerator =
			(ignoredSeed, seatCount) -> new StockPriceEngine().generate(FIXED_SEED, seatCount);
	private final MarketPhaseListener marketPhaseListener =
			new MarketPhaseListener(fixedSeedGenerator, contentService, broadcaster, new ScenarioConfig(),
					new SimpleMeterRegistry());
	private final LedgerPhaseListener ledgerPhaseListener =
			new LedgerPhaseListener(marketPhaseListener, new CompanyService(new ObjectMapper()), gameRegistry, clock,
					broadcaster, new SimpleMeterRegistry());
	private final GameResultStore results = new GameResultStore(clock);
	private final RankingService rankingService =
			new RankingService(marketPhaseListener, ledgerPhaseListener, broadcaster, results, new SimpleMeterRegistry());
	private final ChatService chatService = new ChatService(roomRegistry, broadcaster, clock, new SimpleMeterRegistry());
	private final RoomSnapshotPart roomSnapshotPart = new RoomSnapshotPart(roomRegistry);

	private final GameLoopService gameLoopService = new GameLoopService(roomRegistry, roomService, gameRegistry,
			broadcaster, List.<PhaseListener>of(marketPhaseListener, ledgerPhaseListener, rankingService),
			timer, clock, PROPERTIES);

	private final GameStateService gameStateService = new GameStateService(gameRegistry, new ZeroRoomSequence(),
			clock, List.<SnapshotPart>of(roomSnapshotPart, gameLoopService, marketPhaseListener,
					ledgerPhaseListener, rankingService, chatService));

	{
		closeListeners.add(gameLoopService);
		closeListeners.add(chatService);
		closeListeners.add(results);
	}

	private static Principal guest(String id) {
		return new Principal(PrincipalType.GUEST, id, "손님" + id);
	}

	@Test
	@DisplayName("멀티는 종료 즉시 방과 채팅을 비우고 참가자 결산만 정확히 30분간 제공한다")
	void closesMultiplayerImmediatelyAndExpiresResultsAfterThirtyMinutes() {
		var host = GameLoopFixture.host();
		var player = guest("1");
		var mine = new ResultController(results, () -> host);
		var theirs = new ResultController(results, () -> player);
		var stranger = new ResultController(results, () -> guest("other"));
		for (int i = 0; i < 3; i++) {
			Room room = roomService.createRoom(host, GameMode.MULTI, 2);
			roomService.joinByInviteCode(player, room.inviteCode());
			GameLoopFixture.readyAll(room);
			String id = gameLoopService.start(host, room.roomId());
			chatService.send(host, room.roomId(), "안녕");
			timer.advance(Duration.ofMinutes(15).minusMillis(1));
			assertThat(roomRegistry.findById(room.roomId())).contains(room);
			assertThat(results.result(id)).isEmpty();

			timer.advance(Duration.ofMillis(1));
			assertThat(roomRegistry.findById(room.roomId())).isEmpty();
			assertThat(roomRegistry.findByInviteCode(room.inviteCode())).isEmpty();
			assertThat(gameRegistry.findById(id)).isEmpty();
			assertThat(gameRegistry.gameIdOfRoom(room.roomId())).isEmpty();
			assertThat(chatService.snapshotFor(room.roomId(), 0)).isEqualTo(List.of());
			assertThatThrownBy(() -> gameStateService.stateOf(host, id))
					.extracting(e -> ((ApiException) e).errorCode()).isEqualTo(ErrorCode.GAME_NOT_FOUND);
			assertThat(mine.result(id).rankings()).hasSize(2);
			assertThat(mine.result(id).rumors()).isNotEmpty().allMatch(r -> r.seat() == 0);
			assertThat(theirs.result(id).rumors()).isNotEmpty().allMatch(r -> r.seat() == 1);
			assertThatThrownBy(() -> stranger.result(id))
					.extracting(e -> ((ApiException) e).errorCode()).isEqualTo(ErrorCode.NOT_IN_GAME);

			clock.advance(Duration.ofMinutes(30).minusSeconds(1));
			results.evictExpiredResults();
			assertThat(mine.result(id).gameId()).isEqualTo(id);
			clock.advance(Duration.ofSeconds(1));
			assertThatThrownBy(() -> mine.result(id))
					.extracting(e -> ((ApiException) e).errorCode()).isEqualTo(ErrorCode.GAME_NOT_FOUND);
			assertThat(roomService.closeExpiredRooms()).isZero();
		}
	}

	@Test
	@DisplayName("조회하지 않은 멀티 결산의 만료는 다음 판과 싱글의 24시간 보관에 영향을 주지 않는다")
	void evictsOnlyExpiredMultiplayerResults() {
		var host = GameLoopFixture.host();
		Room solo = roomService.createRoom(host, GameMode.SINGLE);
		String singleId = gameLoopService.start(host, solo.roomId());
		for (int turn = 1; turn <= GameRules.TURNS; turn++) {
			gameLoopService.ready(host, singleId, "ready-" + turn, turn, true);
			timer.advance(PROPERTIES.playbackDuration());
		}
		assertThat(results.result(singleId)).isPresent();
		var ids = new ArrayList<String>();
		for (int i = 0; i < 2; i++) {
			Room room = roomService.createRoom(host, GameMode.MULTI, 2);
			roomService.joinByInviteCode(guest("1"), room.inviteCode());
			GameLoopFixture.readyAll(room);
			ids.add(gameLoopService.start(host, room.roomId()));
			timer.advance(Duration.ofMinutes(15));
		}
		Room next = roomService.createRoom(host, GameMode.MULTI, 2);
		clock.advance(Duration.ofMinutes(15));
		results.evictExpiredResults();
		assertThat(results.result(ids.getFirst())).isEmpty();
		assertThat(results.result(ids.getLast())).isPresent();
		assertThat(results.result(singleId)).isPresent();
		clock.advance(Duration.ofHours(24).minusMinutes(45));
		assertThat(roomService.closeExpiredRooms()).isOne();
		assertThat(results.result(singleId)).isEmpty();
		assertThat(roomRegistry.roomIdOfMember(host.identityKey(), GameMode.MULTI)).contains(next.roomId());
	}

	@Test
	@DisplayName("새로고침 복구: 입장 → 시작 → NEWS 경과 → 준비 완료 → 지켜보기 10틱 뒤 각 자리의 /state가 자기 몫만 담는다")
	void stateReflectsEachSeatsOwnViewAfterNewsAndSomePlayback() {
		Room room = roomService.createRoom(GameLoopFixture.host(), GameMode.MULTI, 4);
		roomService.joinByInviteCode(guest("1"), room.inviteCode());
		GameLoopFixture.readyAll(room);
		String gameId = gameLoopService.start(GameLoopFixture.host(), room.roomId());

		timer.advance(PROPERTIES.newsDuration());
		gameLoopService.ready(GameLoopFixture.host(), gameId, "ready-0", 1, true);
		gameLoopService.ready(guest("1"), gameId, "ready-1", 1, true);
		timer.advance(PROPERTIES.playbackDuration().multipliedBy(10).dividedBy(GameRules.WEEKS_PER_TURN));

		GameStateResponse stateForSeat0 = gameStateService.stateOf(GameLoopFixture.host(), gameId);
		GameStateResponse stateForSeat1 = gameStateService.stateOf(guest("1"), gameId);

		assertThat(stateForSeat0.loop()).isNotNull();
		assertThat(stateForSeat0.room()).isNotNull();
		assertThat(stateForSeat0.ledger()).isNotNull();
		assertThat(stateForSeat0.chat()).isNotNull();

		MarketSnapshot marketForSeat0 = (MarketSnapshot) stateForSeat0.market();
		MarketSnapshot marketForSeat1 = (MarketSnapshot) stateForSeat1.market();
		assertThat(marketForSeat0.revealedCandles().size()).isLessThanOrEqualTo(10);
		assertThat(marketForSeat0.news()).hasSize(1);
		assertThat(marketForSeat0.myRumors()).isNotEqualTo(marketForSeat1.myRumors());
	}

	@Test
	@DisplayName("참가자가 아니면 NOT_IN_GAME을 받는다")
	void stateRejectsANonParticipant() {
		Room room = roomService.createRoom(GameLoopFixture.host(), GameMode.MULTI, 4);
		roomService.joinByInviteCode(guest("1"), room.inviteCode());
		GameLoopFixture.readyAll(room);
		String gameId = gameLoopService.start(GameLoopFixture.host(), room.roomId());

		assertThatThrownBy(() -> gameStateService.stateOf(guest("stranger"), gameId))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_GAME);
	}

	@Test
	@DisplayName("같은 시드로 같은 주차에 주문과 긴급 매도를 하면 1배속과 2배속의 주봉과 최종 결과가 일치한다")
	void sameSeedAndOrdersGiveSameCandlesAndFinalResultAtBothSpeeds() {
		var doubleSpeed = new SnapshotStateIntegrationTest();
		var normal = play(1);
		var fast = doubleSpeed.play(2);
		assertThat(fast.players()).isEqualTo(normal.players());
		assertThat(fast.reveal()).isEqualTo(normal.reveal());
		assertThat(doubleSpeed.candles()).hasSize(520).isEqualTo(candles());
		assertThat(clock.instant()).isEqualTo(NOW.plusSeconds(250));
		assertThat(doubleSpeed.clock.instant()).isEqualTo(NOW.plusSeconds(125));
	}

	private List<Object> candles() {
		return broadcaster.sent().stream().filter(s -> s.type().equals("CANDLE")).map(s -> s.payload()).toList();
	}

	private com.if1997.contract.model.GameResult play(int speed) {
		Principal player = guest("0");
		Room room = roomService.createRoom(player, GameMode.SINGLE);
		String id = gameLoopService.start(player, room.roomId());
		gameLoopService.changeSpeed(player, id, "speed", speed);
		for (int turn = 1; turn <= 10; turn++) {
			if (turn == 1) {
				ledgerPhaseListener.placeOrder(player, id, "trade", "NEULBOM",
						com.if1997.contract.model.Side.BUY, 10);
			}
			gameLoopService.ready(player, id, "ready-" + turn, turn, true);
			var remaining = PROPERTIES.playbackDuration().dividedBy(speed);
			if (turn == 1) {
				var throughWeek13 = remaining.dividedBy(4);
				timer.advance(throughWeek13);
				assertThat(candles()).hasSize(13);
				ledgerPhaseListener.emergencySell(player, id, "emergency", "NEULBOM");
				remaining = remaining.minus(throughWeek13);
			}
			timer.advance(remaining);
		}
		return results.result(id).orElseThrow();
	}

	@Test
	@DisplayName("멀티 종료와 결산 만료 후에도 진행 중인 싱글의 주식과 현금, 거래 내역을 유지한다")
	void preservesSingleStateAfterMultiplayerResultExpires() {
		var player = GameLoopFixture.host();
		var single = roomService.createRoom(player, GameMode.SINGLE);
		var soloId = gameLoopService.start(player, single.roomId());
		for (int turn = 1; turn <= 2; turn++) {
			gameLoopService.ready(player, soloId, "ready-" + turn, turn, true);
			timer.advance(PROPERTIES.playbackDuration());
		}
		ledgerPhaseListener.placeOrder(player, soloId, "trade", "NEULBOM", com.if1997.contract.model.Side.BUY, 10);
		var before = gameStateService.stateOf(player, soloId);
		var trades = List.copyOf(ledgerPhaseListener.trades(single.roomId()));
		assertThat(trades).hasSize(1);
		assertThat(ledgerPhaseListener.portfolio(single.roomId(), 0).holdings()).containsEntry("NEULBOM", 10);
		var multi = roomService.createRoom(player, GameMode.MULTI, 4);
		roomService.joinByInviteCode(guest("1"), multi.inviteCode());
		GameLoopFixture.readyAll(multi);
		var multiId = gameLoopService.start(player, multi.roomId());
		timer.advance(PROPERTIES.newsDuration());
		ledgerPhaseListener.placeOrder(player, multiId, "trade", "NEULBOM", com.if1997.contract.model.Side.BUY, 2);
		assertThat(ledgerPhaseListener.portfolio(multi.roomId(), 0).holdings()).containsEntry("NEULBOM", 2);
		timer.advance(Duration.ofMinutes(15).minus(PROPERTIES.newsDuration()));
		assertThat(results.result(multiId)).isPresent();
		timer.advance(Duration.ofMinutes(30));
		assertThat(results.result(multiId)).isEmpty();
		assertThat(roomRegistry.roomIdOfMember(player.identityKey(), GameMode.MULTI)).isEmpty();
		assertThat(roomRegistry.roomIdOfMember(player.identityKey(), GameMode.SINGLE)).contains(single.roomId());
		var after = gameStateService.stateOf(player, soloId);
		assertThat(after.loop()).isEqualTo(before.loop());
		assertThat(after.ledger()).isEqualTo(before.ledger());
		assertThat(ledgerPhaseListener.trades(single.roomId())).isEqualTo(trades);
		assertThat(((MarketSnapshot) after.market()).revealedCandles()).hasSize(104);
	}
}
