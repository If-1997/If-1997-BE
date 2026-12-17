package com.if1997.domain.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Portfolio;
import com.if1997.contract.model.Side;
import com.if1997.contract.model.Trade;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.ledger.dto.event.WeeklyPortfolioPayload;
import com.if1997.domain.ledger.dto.response.OrderResponse;
import com.if1997.domain.ledger.dto.response.PortfolioResponse;
import com.if1997.domain.market.service.CompanyService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

class LedgerPhaseListenerTest {

	private static final String TAESAN = "TAESAN";
	private static final String DAON = "DAON";

	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final StubMarketView marketView = new StubMarketView();
	/** GameRegistry 대신 테스트에서 gameId→RoomContext를 직접 채워 넣는 가짜 조회. */
	private final Map<String, RoomContext> rooms = new HashMap<>();
	private final LedgerPhaseListener listener = new LedgerPhaseListener(marketView,
			new CompanyService(new ObjectMapper()), gameId -> Optional.ofNullable(rooms.get(gameId)),
			Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), broadcaster, new SimpleMeterRegistry());

	private TestRoom startTrading(int turn, int... seatNumbers) {
		TestRoom room = TestRoom.withSeats(seatNumbers);
		rooms.put("game-1", room);
		listener.onGameStart(room, "game-1");
		listener.onPhaseStart(room, turn, Phase.TRADING);
		return room;
	}

	private TestRoom startPlayback(int turn, int week, int... seatNumbers) {
		TestRoom room = TestRoom.withSeats(seatNumbers);
		rooms.put("game-1", room);
		listener.onGameStart(room, "game-1");
		listener.onPhaseStart(room, turn, Phase.PLAYBACK);
		listener.onPlaybackTick(room, turn, week);
		return room;
	}

	@Test
	@DisplayName("주봉이 공개될 때마다 각 자리의 평가액과 총자산을 본인에게만 보내며 조회와 복구에도 같은 금액을 쓴다")
	void weeklyValuesMatchPrivateEventsAndSnapshots() {
		TestRoom room = startTrading(1, 0, 1);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy", TAESAN, Side.BUY, 100);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		for (int week = 1; week <= 52; week++) {
			marketView.setRevealedClose(TAESAN, 10_000L + week);
			if (week == 52) {
				marketView.setDefaulted(TAESAN);
			}
			listener.onPlaybackTick(room, 1, week);
			assertThat(marketView.lastIsDefaultedCall()).isEqualTo(new StubMarketView.Call(1, week));
			if (week < 52) {
				assertThat(marketView.lastRevealedCloseCall()).isEqualTo(new StubMarketView.Call(1, week));
			}
			long value = week == 52 ? 0L : (10_000L + week) * 100;
			var viewed = listener.viewPortfolio(TestRoom.principal(0), "game-1");
			assertThat(viewed.valuation()).isEqualTo(value);
			assertThat(viewed.totalAsset()).isEqualTo(48_999_000L + value);
			assertThat(listener.snapshotFor(room.roomId(), 0)).isEqualTo(viewed);
			assertThat(broadcaster.sent()).containsExactlyInAnyOrder(
					new RecordingRoomBroadcaster.Sent(room.roomId(), 0, "PORTFOLIO_UPDATED",
							new WeeklyPortfolioPayload(1, week, value, viewed.totalAsset())),
					new RecordingRoomBroadcaster.Sent(room.roomId(), 1, "PORTFOLIO_UPDATED",
							new WeeklyPortfolioPayload(1, week, 0L, 50_000_000L)));
			broadcaster.clear();
		}
	}

	@Test
	@DisplayName("뒷자리 평가가 실패하면 아무에게도 보내지 않고 재시도 성공 후 각자 한 번만 보낸다")
	void publishesOnlyAfterAllSeatsAreValued() {
		TestRoom room = startTrading(1, 0, 1);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(1), "game-1", "buy", TAESAN, Side.BUY, 2);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		marketView.setRevealedClose(TAESAN, Long.MAX_VALUE);
		assertThatThrownBy(() -> listener.onPlaybackTick(room, 1, 1)).isInstanceOf(ArithmeticException.class);
		assertThat(broadcaster.sent()).isEmpty();
		marketView.setRevealedClose(TAESAN, 11_000L);
		listener.onPlaybackTick(room, 1, 1);
		assertThat(broadcaster.sent()).extracting(RecordingRoomBroadcaster.Sent::seat).containsExactlyInAnyOrder(0, 1);
	}

	@Test
	@DisplayName("네 자리 중 한 자리의 자산 전송이 실패해도 다른 자리와 다음 주차는 정상 처리한다")
	void isolatesWeeklyDeliveryFailureInFourPlayerRoom() {
		var delivery = new RecordingRoomBroadcaster() {
			@Override
			public void toSeat(String roomId, int seat, String type, Object payload) {
				if (seat == 1 && payload instanceof WeeklyPortfolioPayload value && value.week() == 1) {
					throw new IllegalStateException("delivery failed");
				}
				super.toSeat(roomId, seat, type, payload);
			}
		};
		var registry = new SimpleMeterRegistry();
		var ledger = new LedgerPhaseListener(marketView, new CompanyService(new ObjectMapper()),
				gameId -> Optional.ofNullable(rooms.get(gameId)), Clock.systemUTC(), delivery, registry);
		TestRoom room = TestRoom.withSeats(0, 1, 2, 3);
		rooms.put("game-1", room);
		ledger.onGameStart(room, "game-1");
		ledger.onPhaseStart(room, 1, Phase.TRADING);
		marketView.setPrice(TAESAN, 10_000L);
		for (int seat = 0; seat < 4; seat++) {
			ledger.placeOrder(TestRoom.principal(seat), "game-1", "buy-" + seat, TAESAN, Side.BUY, seat + 1);
		}
		ledger.onPhaseStart(room, 1, Phase.PLAYBACK);
		for (int week = 1; week <= 2; week++) {
			marketView.setRevealedClose(TAESAN, 11_000L + week);
			ledger.onPlaybackTick(room, 1, week);
			assertThat(delivery.sent()).hasSize(week == 1 ? 3 : 4);
			for (int seat = 0; seat < 4; seat++) {
				long valuation = (11_000L + week) * (seat + 1);
				long total = 50_000_000L - 10_010L * (seat + 1) + valuation;
				assertThat(ledger.snapshotFor(room.roomId(), seat))
						.isInstanceOfSatisfying(PortfolioResponse.class, value -> assertThat(value.totalAsset()).isEqualTo(total));
				if (seat != 1 || week != 1) {
					assertThat(delivery.sent()).contains(new RecordingRoomBroadcaster.Sent(room.roomId(), seat,
							"PORTFOLIO_UPDATED", new WeeklyPortfolioPayload(1, week, valuation, total)));
				}
			}
			delivery.clear();
		}
		// 모니터링(F15-2 #10, 이슈 #106): 자리 알림 전송 실패도 지표로 남아야 운영 중 추적할 수 있다.
		// 실패는 (seat=1, week=1) 한 번뿐이었다.
		assertThat(registry.get("notification.send.failed").tag("source", "ledger_seat").counter().count())
				.isEqualTo(1.0);
	}

	@Test
	@DisplayName("시작하면 모두 현금 5,000만 원에 보유 주식 없이 시작한다")
	void startsWithFiftyMillionCashAndNoHoldings() {
		TestRoom room = startTrading(1, 0, 1);

		Portfolio portfolio = listener.portfolio(room.roomId(), 0);

		assertThat(portfolio.cash()).isEqualTo(50_000_000L);
		assertThat(portfolio.holdings()).isEmpty();
		assertThat(portfolio.emergencySellsLeft()).isEqualTo(3);
	}

	@Test
	@DisplayName("사기는 가격 곱하기 수량 더하기 수수료만큼 현금을 줄이고 보유를 늘린다")
	void buyReducesCashAndIncreasesHoldings() {
		TestRoom room = startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		OrderResponse response = listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 100).response();

		long expectedFee = Math.ceilDiv(10_000L * 100, 1000L);
		assertThat(response.price()).isEqualTo(10_000L);
		assertThat(response.fee()).isEqualTo(expectedFee);
		assertThat(response.portfolio().cash()).isEqualTo(50_000_000L - 10_000L * 100 - expectedFee);
		assertThat(response.portfolio().holdings()).containsEntry(TAESAN, 100);
	}

	@Test
	@DisplayName("팔기는 가격 곱하기 수량 빼기 수수료만큼 현금을 늘리고 보유를 줄인다")
	void sellIncreasesCashAndDecreasesHoldings() {
		TestRoom room = startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 100);

		OrderResponse response = listener.placeOrder(TestRoom.principal(0), "game-1", "sell-1", TAESAN, Side.SELL, 40).response();

		long fee = Math.ceilDiv(10_000L * 40, 1000L);
		assertThat(response.portfolio().holdings()).containsEntry(TAESAN, 60);
		assertThat(response.portfolio().cash())
				.isEqualTo(50_000_000L - 10_000L * 100 - Math.ceilDiv(10_000L * 100, 1000L) + 10_000L * 40 - fee);
	}

	@Test
	@DisplayName("다 팔면 보유 목록에서 그 회사가 사라진다")
	void sellingAllRemovesTheCompanyFromHoldings() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 50);

		OrderResponse response = listener.placeOrder(TestRoom.principal(0), "game-1", "sell-1", TAESAN, Side.SELL, 50).response();

		assertThat(response.portfolio().holdings()).doesNotContainKey(TAESAN);
	}

	@Test
	@DisplayName("현금이 모자란 매수는 INSUFFICIENT_CASH")
	void buyWithoutEnoughCashFails() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 100_000))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.INSUFFICIENT_CASH);
	}

	@Test
	@DisplayName("가진 것보다 많이 파는 매도는 INSUFFICIENT_SHARES")
	void sellMoreThanOwnedFails() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.SELL, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.INSUFFICIENT_SHARES);
	}

	@Test
	@DisplayName("같은 clientOrderId로 다시 주문하면 한 번만 체결되고 같은 응답을 돌려준다")
	void sameClientOrderIdOnlyFillsOnce() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		var first = listener.placeOrder(TestRoom.principal(0), "game-1", "dup-1", TAESAN, Side.BUY, 100);
		var second = listener.placeOrder(TestRoom.principal(0), "game-1", "dup-1", TAESAN, Side.BUY, 100);

		assertThat(first.replayed()).isFalse();
		assertThat(second.replayed()).isTrue();
		assertThat(second.response()).isEqualTo(first.response());
		assertThat(listener.portfolio("room-1", 0).holdings()).containsEntry(TAESAN, 100);
	}

	@Test
	@DisplayName("다른 사람의 같은 clientOrderId는 서로 섞이지 않는다")
	void clientOrderIdIsScopedPerSeat() {
		startTrading(1, 0, 1);
		marketView.setPrice(TAESAN, 10_000L);

		listener.placeOrder(TestRoom.principal(0), "game-1", "same-id", TAESAN, Side.BUY, 10);
		listener.placeOrder(TestRoom.principal(1), "game-1", "same-id", TAESAN, Side.BUY, 20);

		assertThat(listener.portfolio("room-1", 0).holdings()).containsEntry(TAESAN, 10);
		assertThat(listener.portfolio("room-1", 1).holdings()).containsEntry(TAESAN, 20);
	}

	@Test
	@DisplayName("사고팔기 단계가 아니면 PHASE_CLOSED")
	void orderingOutsideTradingPhaseFails() {
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onGameStart(room, "game-1");
		listener.onPhaseStart(room, 1, Phase.NEWS);
		marketView.setPrice(TAESAN, 10_000L);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.PHASE_CLOSED);
	}

	@Test
	@DisplayName("부도난 회사는 주문하면 COMPANY_DEFAULTED")
	void orderingADefaultedCompanyFails() {
		startTrading(1, 0);
		marketView.setDefaulted(TAESAN);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.COMPANY_DEFAULTED);
	}

	@Test
	@DisplayName("모르는 회사 코드는 INVALID_REQUEST")
	void orderingAnUnknownCompanyFails() {
		startTrading(1, 0);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", "UNKNOWN", Side.BUY, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.INVALID_REQUEST);
	}

	@Test
	@DisplayName("참가자가 아니면 NOT_IN_GAME")
	void orderingAsANonParticipantFails() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(99), "game-1", "order-1", TAESAN, Side.BUY, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_GAME);
	}

	@Test
	@DisplayName("없는 게임이면 GAME_NOT_FOUND")
	void orderingAnUnknownGameFails() {
		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "no-such-game", "order-1", TAESAN, Side.BUY, 1))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.GAME_NOT_FOUND);
	}

	@Test
	@DisplayName("최대 수량(수수료를 역산해 가진 현금으로 살 수 있는 가장 많은 수량)을 그대로 주문해도 체결된다")
	void maxQuantityIncludingFeeSucceeds() {
		startTrading(1, 0);
		long price = 9999L;
		marketView.setPrice(TAESAN, price);
		long cash = 50_000_000L;

		// 가격 * 수량 + ceil(가격 * 수량 / 1000) <= cash 를 만족하는 가장 큰 수량을 이진 탐색으로 찾는다.
		int low = 0;
		int high = (int) (cash / price);
		while (low < high) {
			int mid = (low + high + 1) / 2;
			long cost = price * mid + Math.ceilDiv(price * mid, 1000L);
			if (cost <= cash) {
				low = mid;
			} else {
				high = mid - 1;
			}
		}
		int maxQuantity = low;

		OrderResponse response = listener.placeOrder(TestRoom.principal(0), "game-1", "max-1", TAESAN, Side.BUY, maxQuantity).response();

		assertThat(response.portfolio().cash()).isGreaterThanOrEqualTo(0L);
	}

	@Test
	@DisplayName("주문은 방의 마지막 활동 시각을 남긴다")
	void orderingRecordsRoomActivity() {
		TestRoom room = startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);

		listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 1);

		assertThat(room.lastActivity()).isNotNull();
	}

	@Test
	@DisplayName("내 포트폴리오 조회는 현금, 보유, 평가 금액, 총자산을 함께 돌려준다")
	void portfolioViewIncludesValuationAndTotalAsset() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		marketView.setPrice(DAON, 20_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-2", DAON, Side.BUY, 5);

		PortfolioResponse response = listener.viewPortfolio(TestRoom.principal(0), "game-1");

		long expectedValuation = 10_000L * 10 + 20_000L * 5;
		assertThat(response.valuation()).isEqualTo(expectedValuation);
		assertThat(response.totalAsset()).isEqualTo(response.cash() + expectedValuation);
		assertThat(response.emergencySellsLeft()).isEqualTo(3);
	}

	@Test
	@DisplayName("부도난 회사의 보유분은 평가 금액에 들어가지 않는다")
	void defaultedHoldingsAreExcludedFromValuation() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		marketView.setDefaulted(TAESAN);

		PortfolioResponse response = listener.viewPortfolio(TestRoom.principal(0), "game-1");

		assertThat(response.valuation()).isZero();
	}

	@Test
	@DisplayName("가격 곱하기 수량이 long 범위를 넘으면 틀린 값 대신 예외로 멈춘다")
	void orderOverflowingLongRangeThrowsInsteadOfWrappingSilently() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, Long.MAX_VALUE / 2);

		assertThatThrownBy(() ->
				listener.placeOrder(TestRoom.principal(0), "game-1", "order-1", TAESAN, Side.BUY, 3))
				.isInstanceOf(ArithmeticException.class);
	}

	@Test
	@DisplayName("포트폴리오 평가 금액이 long 범위를 넘으면 예외로 멈춘다")
	void portfolioValuationOverflowingLongRangeThrows() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		marketView.setPrice(TAESAN, Long.MAX_VALUE / 2);

		assertThatThrownBy(() -> listener.viewPortfolio(TestRoom.principal(0), "game-1"))
				.isInstanceOf(ArithmeticException.class);
	}

	@Test
	@DisplayName("정상 종료된 게임도 포트폴리오를 조회할 수 있다 (9가 늦게 읽는다)")
	void portfolioStaysAfterANormalGameEnd() {
		TestRoom room = startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);

		listener.onGameEnd(room, false);

		Portfolio portfolio = listener.portfolio(room.roomId(), 0);
		assertThat(portfolio.holdings()).containsEntry(TAESAN, 10);
	}

	@Test
	@DisplayName("중단된 게임은 장부 상태를 바로 정리한다")
	void abortedGameCleansUpLedgerStateImmediately() {
		TestRoom room = startTrading(1, 0);

		listener.onGameEnd(room, true);

		Portfolio portfolio = listener.portfolio(room.roomId(), 0);
		assertThat(portfolio.cash()).isZero();
		assertThatThrownBy(() -> listener.viewPortfolio(TestRoom.principal(0), "game-1"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.GAME_NOT_FOUND);
	}

	@Test
	@DisplayName("release()를 부르면 정상 종료된 방의 장부 상태도 지워진다 (10a가 다 읽은 뒤에 부름)")
	void releaseCleansUpStateOfANormallyEndedGame() {
		TestRoom room = startTrading(1, 0);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		listener.onGameEnd(room, false);

		listener.release(room.roomId());

		Portfolio portfolio = listener.portfolio(room.roomId(), 0);
		assertThat(portfolio.cash()).isZero();
		assertThat(portfolio.holdings()).isEmpty();
	}

	@Test
	@DisplayName("key는 ledger이다")
	void keyIsLedger() {
		assertThat(listener.key()).isEqualTo("ledger");
	}

	@Test
	@DisplayName("스냅샷은 viewPortfolio와 같은 모양으로 현금·보유·평가·총자산을 담는다")
	void snapshotMatchesViewPortfolioShape() {
		TestRoom room = startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);

		PortfolioResponse snapshot = (PortfolioResponse) listener.snapshotFor(room.roomId(), 0);
		PortfolioResponse viewed = listener.viewPortfolio(TestRoom.principal(0), "game-1");

		assertThat(snapshot).isEqualTo(viewed);
	}

	@Test
	@DisplayName("시작하지 않은 방이면 null을 돌려준다")
	void snapshotForUnknownRoomIsNull() {
		assertThat(listener.snapshotFor("missing-room", 0)).isNull();
	}

	@Test
	@DisplayName("지켜보기 중 긴급 매도는 보유분 전부를 공개된 종가로 팔아 현금을 늘리고 긴급 매도 횟수를 하나 줄인다")
	void emergencySellLiquidatesEntireHoldingAtRevealedCloseAndUsesOneSlot() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		OrderResponse buyResponse = listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 100).response();
		long cashAfterBuy = buyResponse.portfolio().cash();
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);
		marketView.setRevealedClose(TAESAN, 9_000L);

		OrderResponse response = listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN).response();

		long fee = Math.ceilDiv(9_000L * 100, 1000L);
		assertThat(response.price()).isEqualTo(9_000L);
		assertThat(response.fee()).isEqualTo(fee);
		assertThat(response.portfolio().holdings()).doesNotContainKey(TAESAN);
		assertThat(response.portfolio().emergencySellsLeft()).isEqualTo(2);
		assertThat(response.portfolio().cash()).isEqualTo(cashAfterBuy + 9_000L * 100 - fee);
	}

	@Test
	@DisplayName("긴급 매도는 일반 매수와 다른 가격(공개된 종가)을 쓴다")
	void emergencySellUsesRevealedCloseNotTradePrice() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);
		marketView.setRevealedClose(TAESAN, 7_000L);

		OrderResponse response = listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN).response();

		assertThat(response.price()).isEqualTo(7_000L);
	}

	@Test
	@DisplayName("긴급 매도는 지금 턴·지금 공개된 주차로 공개 종가·부도 여부를 묻는다 (전년 종가 기준이 아니다)")
	void emergencySellQueriesCurrentTurnAndRevealedWeek() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 3, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 3, 4);

		listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN);

		assertThat(marketView.lastRevealedCloseCall()).isEqualTo(new StubMarketView.Call(3, 4));
		assertThat(marketView.lastIsDefaultedCall()).isEqualTo(new StubMarketView.Call(3, 4));
	}

	@Test
	@DisplayName("지켜보기 단계가 아니면 긴급 매도도 PHASE_CLOSED")
	void emergencySellOutsidePlaybackPhaseFails() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.PHASE_CLOSED);
	}

	@Test
	@DisplayName("지켜보기에 들어갔지만 첫 틱이 아직 안 왔으면(week=0) PHASE_CLOSED")
	void emergencySellBeforeFirstPlaybackTickFails() {
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onGameStart(room, "game-1");
		marketView.setPrice(TAESAN, 10_000L);
		listener.onPhaseStart(room, 1, Phase.TRADING);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.PHASE_CLOSED);
	}

	@Test
	@DisplayName("보유가 없는 회사의 긴급 매도는 INSUFFICIENT_SHARES")
	void emergencySellWithoutHoldingFails() {
		startPlayback(1, 1, 0);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.INSUFFICIENT_SHARES);
	}

	@Test
	@DisplayName("긴급 매도를 3번 다 쓰면 네 번째는 NO_EMERGENCY_SELL_LEFT")
	void emergencySellFailsAfterUsingAllSlots() {
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onGameStart(room, "game-1");
		marketView.setPrice(TAESAN, 10_000L);
		marketView.setRevealedClose(TAESAN, 10_000L);

		for (int i = 1; i <= 4; i++) {
			listener.onPhaseStart(room, i, Phase.TRADING);
			listener.placeOrder(TestRoom.principal(0), "game-1", "buy-" + i, TAESAN, Side.BUY, 10);
			listener.onPhaseStart(room, i, Phase.PLAYBACK);
			listener.onPlaybackTick(room, i, 1);
			if (i < 4) {
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-" + i, TAESAN);
			}
		}

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-4", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NO_EMERGENCY_SELL_LEFT);
	}

	@Test
	@DisplayName("부도난 회사는 긴급 매도도 COMPANY_DEFAULTED")
	void emergencySellOfADefaultedCompanyFails() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);
		marketView.setDefaulted(TAESAN);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.COMPANY_DEFAULTED);
	}

	@Test
	@DisplayName("모르는 회사 코드의 긴급 매도는 INVALID_REQUEST")
	void emergencySellOfAnUnknownCompanyFails() {
		startPlayback(1, 1, 0);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", "UNKNOWN"))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.INVALID_REQUEST);
	}

	@Test
	@DisplayName("같은 clientOrderId로 다시 긴급 매도를 요청하면 한 번만 체결되고 같은 응답을 돌려준다")
	void sameClientOrderIdOnlyFillsEmergencySellOnce() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);

		var first = listener.emergencySell(TestRoom.principal(0), "game-1", "dup-1", TAESAN);
		var second = listener.emergencySell(TestRoom.principal(0), "game-1", "dup-1", TAESAN);

		assertThat(first.replayed()).isFalse();
		assertThat(second.replayed()).isTrue();
		assertThat(second.response()).isEqualTo(first.response());
		assertThat(listener.portfolio("room-1", 0).emergencySellsLeft()).isEqualTo(2);
	}

	@Test
	@DisplayName("같은 clientOrderId를 다른 회사에 재사용하면 캐시된 응답이 아니라 그 회사를 실제로 판다")
	void reusingClientOrderIdForADifferentCompanyDoesNotReturnTheOtherCompanysCachedResponse() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		marketView.setPrice(DAON, 20_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-taesan", TAESAN, Side.BUY, 10);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-daon", DAON, Side.BUY, 5);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);

		OrderResponse taesanResponse = listener.emergencySell(TestRoom.principal(0), "game-1", "o1", TAESAN).response();
		OrderResponse daonResponse = listener.emergencySell(TestRoom.principal(0), "game-1", "o1", DAON).response();

		assertThat(daonResponse).isNotEqualTo(taesanResponse);
		assertThat(daonResponse.price()).isEqualTo(20_000L);
		assertThat(daonResponse.portfolio().holdings()).doesNotContainKey(DAON);
		assertThat(daonResponse.portfolio().emergencySellsLeft()).isEqualTo(1);
	}

	@Test
	@DisplayName("일반 주문과 긴급 매도가 같은 clientOrderId를 각각 써도 서로 섞이지 않는다")
	void placeOrderAndEmergencySellDoNotShareIdempotencyCache() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "same-id", TAESAN, Side.BUY, 20);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);

		OrderResponse emergencyResponse = listener.emergencySell(TestRoom.principal(0), "game-1", "same-id", TAESAN).response();

		assertThat(emergencyResponse.portfolio().holdings()).doesNotContainKey(TAESAN);
	}

	@Test
	@DisplayName("긴급 매도 기록은 week와 emergency=true를 채운 Trade로 남는다")
	void emergencySellRecordsTradeWithWeekAndEmergencyFlag() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 2);

		listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN);

		Trade trade = listener.trades(room.roomId()).get(1);
		assertThat(trade.week()).isEqualTo(2);
		assertThat(trade.emergency()).isTrue();
		assertThat(trade.side()).isEqualTo(Side.SELL);
	}

	@Test
	@DisplayName("긴급 매도도 방의 마지막 활동 시각을 남긴다")
	void emergencySellRecordsRoomActivity() {
		startTrading(1, 0);
		marketView.setPrice(TAESAN, 10_000L);
		listener.placeOrder(TestRoom.principal(0), "game-1", "buy-1", TAESAN, Side.BUY, 10);
		TestRoom room = TestRoom.withSeats(0);
		rooms.put("game-1", room);
		listener.onPhaseStart(room, 1, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 1);

		listener.emergencySell(TestRoom.principal(0), "game-1", "emg-1", TAESAN);

		assertThat(room.lastActivity()).isNotNull();
	}

	@Test
	@DisplayName("긴급 매도도 참가자가 아니면 NOT_IN_GAME, 없는 게임이면 GAME_NOT_FOUND")
	void emergencySellValidatesParticipantAndGame() {
		startPlayback(1, 1, 0);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(99), "game-1", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.NOT_IN_GAME);

		assertThatThrownBy(() ->
				listener.emergencySell(TestRoom.principal(0), "no-such-game", "emg-1", TAESAN))
				.isInstanceOf(ApiException.class)
				.extracting(e -> ((ApiException) e).errorCode())
				.isEqualTo(ErrorCode.GAME_NOT_FOUND);
	}

	@Test
	@DisplayName("같은 주나 지난 주 알림은 반복하지 않고 다음 턴의 같은 주는 다시 평가한다")
	void ignoresRepeatedAndStaleWeeksAcrossTurns() {
		var room = startPlayback(1, 1, 0);
		listener.onPlaybackTick(room, 1, 1);
		listener.onPlaybackTick(room, 1, 2);
		listener.onPlaybackTick(room, 1, 1);
		assertThat(broadcaster.sent()).hasSize(2);

		listener.onPhaseStart(room, 2, Phase.PLAYBACK);
		listener.onPlaybackTick(room, 1, 52);
		listener.onPlaybackTick(room, 2, 1);
		assertThat(broadcaster.sent()).hasSize(3);
		assertThat(broadcaster.sent().getLast().payload())
				.isEqualTo(new WeeklyPortfolioPayload(2, 1, 0, 50_000_000L));
	}
}
