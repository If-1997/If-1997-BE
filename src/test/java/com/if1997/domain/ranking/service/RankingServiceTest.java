package com.if1997.domain.ranking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.event.RoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.game.PhaseListenerOrder;
import com.if1997.contract.ledger.LedgerView;
import com.if1997.contract.market.MarketView;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Outcome;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.RevealedRumor;
import com.if1997.contract.model.Scenario;
import com.if1997.contract.model.Trade;
import com.if1997.domain.ranking.dto.event.GameFinishedPayload;
import com.if1997.domain.ranking.dto.event.RankingUpdatedPayload;
import com.if1997.domain.ranking.dto.response.RankingEntry;

class RankingServiceTest {

	private static final String GAME_ID = "game-1";
	private static final Reveal REVEAL = new Reveal(
			new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.INTERNET),
			List.of(new RevealedRumor(1, 0, "TAESAN", Direction.UP, true)));

	private StubMarketView market;
	private StubLedgerView ledger;
	private RecordingRoomBroadcaster broadcaster;
	private GameResultStore store;
	private RankingService service;

	@BeforeEach
	void setUp() {
		market = new StubMarketView();
		ledger = new StubLedgerView();
		broadcaster = new RecordingRoomBroadcaster();
		store = new GameResultStore(Clock.systemUTC());
		service = new RankingService(market, ledger, broadcaster, store, new SimpleMeterRegistry());
	}

	private void playTurn(TestRoom room, int turn) {
		for (int week = 1; week <= 52; week++) {
			service.onPlaybackTick(room, turn, week);
		}
	}

	private List<Sent> sentOfType(String type) {
		return broadcaster.sent().stream().filter(sent -> sent.type().equals(type)).toList();
	}

	@Test
	void 지켜보기의_52번째_주에서만_RANKING_UPDATED를_방_전체에_보낸다() {
		TestRoom room = TestRoom.withSeats(0, 1);
		service.onGameStart(room, GAME_ID);
		service.onPhaseStart(room, 1, Phase.PLAYBACK);

		for (int week = 1; week < 52; week++) {
			service.onPlaybackTick(room, 1, week);
		}
		assertThat(broadcaster.sent()).isEmpty();

		service.onPlaybackTick(room, 1, 52);
		assertThat(broadcaster.sent()).singleElement().satisfies(sent -> {
			assertThat(sent.roomId()).isEqualTo(TestRoom.ROOM_ID);
			assertThat(sent.seat()).isNull();
			assertThat(sent.type()).isEqualTo("RANKING_UPDATED");
			assertThat(((RankingUpdatedPayload) sent.payload()).turn()).isEqualTo(1);
		});
	}

	@Test
	void 자산은_현금과_그_해_52번째_주_종가로_계산하고_닉네임과_공동_순위를_담는다() {
		TestRoom room = TestRoom.withSeats(0, 2, 3);
		ledger.put(0, new Portfolio(1_000_000L, Map.of("TAESAN", 100), 3));
		ledger.put(2, new Portfolio(2_000_000L, Map.of(), 3));
		ledger.put(3, new Portfolio(5_000_000L, Map.of("DAON", 10), 3));
		market.close("TAESAN", 10_000L);
		market.close("DAON", 100_000L);
		service.onGameStart(room, GAME_ID);

		service.onPlaybackTick(room, 3, 52);

		RankingUpdatedPayload payload = (RankingUpdatedPayload) sentOfType("RANKING_UPDATED").getFirst().payload();
		assertThat(payload.turn()).isEqualTo(3);
		assertThat(payload.rankings())
				.extracting(RankingEntry::seat, RankingEntry::nickname, RankingEntry::asset, RankingEntry::rank)
				.containsExactly(
						tuple(3, "손님3", 6_000_000L, 1),
						tuple(0, "손님0", 2_000_000L, 2),
						tuple(2, "손님2", 2_000_000L, 2));
		assertThat(market.askedTurnWeeks).containsOnly(List.of(3, 52));
	}

	@Test
	void 부도_종목은_0원으로_평가한다() {
		TestRoom room = TestRoom.withSeats(0);
		ledger.put(0, new Portfolio(300L, Map.of("TAESAN", 1_000), 3));
		market.close("TAESAN", 5_000L);
		market.defaulted("TAESAN");
		service.onGameStart(room, GAME_ID);

		service.onPlaybackTick(room, 2, 52);

		RankingUpdatedPayload payload = (RankingUpdatedPayload) sentOfType("RANKING_UPDATED").getFirst().payload();
		assertThat(payload.rankings()).extracting(RankingEntry::asset).containsExactly(300L);
	}

	@Test
	void 시작하지_않은_방은_순위를_보내지_않는다() {
		service.onPlaybackTick(TestRoom.withSeats(0), 1, 52);

		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 정상_종료하면_마지막_턴의_순위와_outcome과_결과_공개를_결과로_남기고_GAME_FINISHED를_보낸다() {
		TestRoom room = TestRoom.withSeats(0, 1, 2);
		ledger.put(0, new Portfolio(30_000_000L, Map.of(), 3));
		ledger.put(1, new Portfolio(9_999_999L, Map.of(), 3));
		ledger.put(2, new Portfolio(8_000_000L, Map.of("TAESAN", 200), 3));
		market.close("TAESAN", 10_000L);
		market.reveal = REVEAL;
		service.onGameStart(room, GAME_ID);
		for (int turn = 1; turn <= 10; turn++) {
			playTurn(room, turn);
		}

		service.onGameEnd(room, false);

		GameResult result = store.result(GAME_ID).orElseThrow();
		assertThat(result.roomId()).isEqualTo(TestRoom.ROOM_ID);
		assertThat(result.mode()).isEqualTo(GameMode.MULTI);
		assertThat(result.reveal()).isEqualTo(REVEAL);
		assertThat(result.players())
				.extracting(PlayerResult::seat, PlayerResult::finalCash, PlayerResult::finalAsset,
						PlayerResult::rank, PlayerResult::outcome)
				.containsExactly(
						tuple(0, 30_000_000L, 30_000_000L, 1, Outcome.SURVIVED),
						tuple(2, 8_000_000L, 10_000_000L, 2, Outcome.BARELY),
						tuple(1, 9_999_999L, 9_999_999L, 3, Outcome.BANKRUPT));
		assertThat(result.players().getFirst().principal()).isEqualTo(TestRoom.principal(0));
		assertThat(result.players()).allMatch(PlayerResult::finishedConnected);
		assertThat(market.askedTurnWeeks).contains(List.of(10, 52));

		assertThat(sentOfType("RANKING_UPDATED")).hasSize(10);
		assertThat(broadcaster.sent().getLast().type()).isEqualTo("GAME_FINISHED");
		assertThat(broadcaster.sent().getLast().payload()).isEqualTo(new GameFinishedPayload(GAME_ID));
	}

	@Test
	@DisplayName("멀티 방 정리 알림을 두 번 받아도 결산은 유지한다")
	void preservesMultiplayerResultAfterRepeatedRoomClosure() {
		TestRoom room = TestRoom.withSeats(0);
		ledger.put(0, new Portfolio(30_000_000L, Map.of(), 3));
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);
		service.onGameEnd(room, false);
		var saved = store.result(GAME_ID).orElseThrow();
		store.onRoomClosed(room);
		store.onRoomClosed(room);
		assertThat(store.result(GAME_ID)).containsSame(saved);
		assertThat(saved.players().getFirst().finalAsset()).isEqualTo(30_000_000L);
	}

	@Test
	void 최종_결과는_마지막_틱_뒤에_바뀐_장부도_반영한다() {
		TestRoom room = TestRoom.withSeats(0);
		ledger.put(0, new Portfolio(1_000_000L, Map.of(), 3));
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);

		ledger.put(0, new Portfolio(12_000_000L, Map.of(), 3));
		service.onGameEnd(room, false);

		PlayerResult player = store.result(GAME_ID).orElseThrow().players().getFirst();
		assertThat(player.finalAsset()).isEqualTo(12_000_000L);
		assertThat(player.outcome()).isEqualTo(Outcome.BARELY);
	}

	@Test
	void 결과를_먼저_남긴_뒤에_GAME_FINISHED를_보낸다() {
		TestRoom room = TestRoom.withSeats(0);
		List<Boolean> resultExistedWhenSent = new ArrayList<>();
		RoomBroadcaster checking = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				if (type.equals("GAME_FINISHED")) {
					resultExistedWhenSent.add(store.result(GAME_ID).isPresent());
				}
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
			}
		};
		service = new RankingService(market, ledger, checking, store, new SimpleMeterRegistry());
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);

		service.onGameEnd(room, false);

		assertThat(resultExistedWhenSent).containsExactly(true);
	}

	@Test
	void 중단된_게임은_결과를_남기지_않고_GAME_FINISHED도_보내지_않는다() {
		TestRoom room = TestRoom.withSeats(0, 1);
		service.onGameStart(room, GAME_ID);
		playTurn(room, 1);

		service.onGameEnd(room, true);

		assertThat(store.result(GAME_ID)).isEmpty();
		assertThat(sentOfType("GAME_FINISHED")).isEmpty();
	}

	@Test
	void 알림_전송이_실패해도_결과는_남는다() {
		TestRoom room = TestRoom.withSeats(0);
		RoomBroadcaster failing = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
				throw new IllegalStateException("전송 실패");
			}
		};
		service = new RankingService(market, ledger, failing, store, new SimpleMeterRegistry());
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);

		service.onGameEnd(room, false);

		assertThat(store.result(GAME_ID)).isPresent();
	}

	@Test
	void 계산과_전송은_방_락_안에서_한다() {
		TestRoom room = TestRoom.withSeats(0);
		List<Boolean> lockedWhenSent = new ArrayList<>();
		RoomBroadcaster checking = new RoomBroadcaster() {
			@Override
			public void toRoom(String roomId, String type, Object payload) {
				lockedWhenSent.add(room.isLockedByCurrentThread());
			}

			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
			}
		};
		service = new RankingService(market, ledger, checking, store, new SimpleMeterRegistry());
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);
		service.onGameEnd(room, false);

		assertThat(lockedWhenSent).hasSize(2).containsOnly(true);
	}

	@Test
	void 순위_순서는_게임_루프의_RANKING_순서로_장부_뒤_결과_저장_앞이다() {
		Order order = AnnotationUtils.findAnnotation(RankingService.class, Order.class);

		assertThat(order).isNotNull();
		assertThat(order.value()).isEqualTo(PhaseListenerOrder.RANKING)
				.isGreaterThan(PhaseListenerOrder.LEDGER)
				.isLessThan(PhaseListenerOrder.RESULT_STORE);
	}

	@Test
	void 마지막_틱이_먼저_오지_않아도_정상_종료하면_10턴_종가로_결과를_남긴다() {
		TestRoom room = TestRoom.withSeats(0);
		ledger.put(0, new Portfolio(1_000_000L, Map.of("TAESAN", 100), 3));
		market.close("TAESAN", 20_000L);
		service.onGameStart(room, GAME_ID);

		service.onGameEnd(room, false);

		PlayerResult player = store.result(GAME_ID).orElseThrow().players().getFirst();
		assertThat(player.finalAsset()).isEqualTo(3_000_000L);
		assertThat(market.askedTurnWeeks).containsOnly(List.of(10, 52));
		assertThat(sentOfType("GAME_FINISHED")).hasSize(1);
	}

	@Test
	void 정상_종료하면_방의_순위_상태를_지운다() {
		TestRoom room = TestRoom.withSeats(0);
		service.onGameStart(room, GAME_ID);
		playTurn(room, 10);

		service.onGameEnd(room, false);

		assertThat(service.hasState(TestRoom.ROOM_ID)).isFalse();
	}

	@Test
	void 중단되면_방의_순위_상태를_지워_뒤늦은_틱에도_순위를_보내지_않는다() {
		TestRoom room = TestRoom.withSeats(0);
		service.onGameStart(room, GAME_ID);

		service.onGameEnd(room, true);
		service.onPlaybackTick(room, 1, 52);

		assertThat(service.hasState(TestRoom.ROOM_ID)).isFalse();
		assertThat(broadcaster.sent()).isEmpty();
	}

	@Test
	void 최종_계산이_실패해도_방의_순위_상태는_지운다() {
		TestRoom room = TestRoom.withSeats(0);
		ledger.put(0, new Portfolio(Long.MAX_VALUE, Map.of("TAESAN", 1), 3));
		market.close("TAESAN", 1L);
		service.onGameStart(room, GAME_ID);

		assertThatThrownBy(() -> service.onGameEnd(room, false)).isInstanceOf(ArithmeticException.class);

		assertThat(service.hasState(TestRoom.ROOM_ID)).isFalse();
		assertThat(store.result(GAME_ID)).isEmpty();
	}

	@Test
	@DisplayName("key는 ranking이다")
	void keyIsRanking() {
		assertThat(service.key()).isEqualTo("ranking");
	}

	@Test
	@DisplayName("1턴도 끝나기 전이면 null을 돌려준다")
	void snapshotBeforeAnyTurnEndsIsNull() {
		TestRoom room = TestRoom.withSeats(0, 1);
		service.onGameStart(room, GAME_ID);

		assertThat(service.snapshotFor(TestRoom.ROOM_ID, 0)).isNull();
	}

	@Test
	@DisplayName("1턴이 끝난 뒤에는 방금 보낸 RANKING_UPDATED와 같은 순위를 담는다")
	void snapshotAfterATurnEndsMatchesTheLatestBroadcast() {
		TestRoom room = TestRoom.withSeats(0, 1);
		ledger.put(0, new Portfolio(5_000_000L, Map.of(), 3));
		ledger.put(1, new Portfolio(1_000_000L, Map.of(), 3));
		service.onGameStart(room, GAME_ID);

		service.onPlaybackTick(room, 1, 52);

		RankingUpdatedPayload broadcasted = (RankingUpdatedPayload) sentOfType("RANKING_UPDATED").getFirst().payload();
		Object snapshot = service.snapshotFor(TestRoom.ROOM_ID, 0);
		assertThat(snapshot).isEqualTo(broadcasted);
	}

	@Test
	@DisplayName("시작하지 않은 방이면 null을 돌려준다")
	void snapshotForUnknownRoomIsNull() {
		assertThat(service.snapshotFor("missing-room", 0)).isNull();
	}

	/** 회사별 종가와 부도를 정할 수 있는 시장. 물어본 (turn, week)를 남긴다. */
	private static final class StubMarketView implements MarketView {

		private final Map<String, Long> closes = new HashMap<>();
		private final Set<String> defaulted = new HashSet<>();
		private final Set<List<Integer>> askedTurnWeeks = new HashSet<>();
		private Reveal reveal = new Reveal(new Scenario(CrisisSeverity.WEAK, RecoverySpeed.FAST, BoomSector.EXPORT),
				List.of());

		void close(String companyCode, long price) {
			closes.put(companyCode, price);
		}

		void defaulted(String companyCode) {
			defaulted.add(companyCode);
		}

		@Override
		public long tradePrice(String roomId, String companyCode, int turn) {
			throw new UnsupportedOperationException("순위는 매매 가격을 쓰지 않는다");
		}

		@Override
		public long revealedClose(String roomId, String companyCode, int turn, int week) {
			askedTurnWeeks.add(List.of(turn, week));
			return closes.get(companyCode);
		}

		@Override
		public boolean isDefaulted(String roomId, String companyCode, int turn, int week) {
			askedTurnWeeks.add(List.of(turn, week));
			return defaulted.contains(companyCode);
		}

		@Override
		public Reveal reveal(String roomId) {
			return reveal;
		}

		@Override
		public long seed(String roomId) {
			throw new UnsupportedOperationException("이 테스트에서는 쓰지 않는다.");
		}

		@Override
		public void release(String roomId) {
		}
	}

	/** 자리별 포트폴리오를 정할 수 있는 장부. 정하지 않은 자리는 빈 포트폴리오다. */
	private static final class StubLedgerView implements LedgerView {

		private final Map<Integer, Portfolio> portfolios = new HashMap<>();

		void put(int seat, Portfolio portfolio) {
			portfolios.put(seat, portfolio);
		}

		@Override
		public Portfolio portfolio(String roomId, int seat) {
			return portfolios.getOrDefault(seat, new Portfolio(0L, Map.of(), 3));
		}

		@Override
		public List<Trade> trades(String roomId) {
			return List.of();
		}

		@Override
		public void release(String roomId) {
		}
	}
}
