package com.if1997.domain.ledger.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Principal;
import com.if1997.contract.room.RoomContext;
import com.if1997.domain.ledger.service.LedgerPhaseListener;
import com.if1997.domain.ledger.service.StubMarketView;
import com.if1997.domain.ledger.service.TestRoom;
import com.if1997.domain.market.service.CompanyService;
import com.if1997.global.exception.GlobalExceptionHandler;

class OrderControllerTest {

	private static final String TAESAN = "TAESAN";

	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final StubMarketView marketView = new StubMarketView();
	/** GameRegistry 대신 테스트에서 gameId→RoomContext를 직접 채워 넣는 가짜 조회. */
	private final Map<String, RoomContext> rooms = new HashMap<>();
	private final LedgerPhaseListener ledgerPhaseListener = new LedgerPhaseListener(marketView,
			new CompanyService(new ObjectMapper()), gameId -> Optional.ofNullable(rooms.get(gameId)),
			Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), broadcaster, new SimpleMeterRegistry());
	private MockMvc mockMvc;
	/** 지금 요청을 보낸 사람. */
	private Principal current = TestRoom.principal(0);

	@BeforeEach
	void setUp() {
		OrderController controller = new OrderController(ledgerPhaseListener, () -> current);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private void gameInTrading(int... seatNumbers) {
		TestRoom room = TestRoom.withSeats(seatNumbers);
		rooms.put("game-1", room);
		ledgerPhaseListener.onGameStart(room, "game-1");
		ledgerPhaseListener.onPhaseStart(room, 1, Phase.TRADING);
	}

	private ResultActions order(String gameId, String body) throws Exception {
		return mockMvc.perform(post("/api/games/{gameId}/orders", gameId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private ResultActions emergencySell(String gameId, String body) throws Exception {
		return mockMvc.perform(post("/api/games/{gameId}/emergency-sell", gameId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	private ResultActions portfolio(String gameId) throws Exception {
		return mockMvc.perform(get("/api/games/{gameId}/portfolio", gameId));
	}

	@Test
	@DisplayName("주문이 체결되면 가격·수수료·포트폴리오를 돌려준다")
	void placingAnOrderReturnsPriceFeeAndPortfolio() throws Exception {
		gameInTrading(0);
		marketView.setPrice(TAESAN, 10_000L);

		order("game-1", "{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.price").value(10_000))
				.andExpect(jsonPath("$.portfolio.holdings.TAESAN").value(10));
	}

	@Test
	@DisplayName("body에 값이 빠지거나 잘못되면 400 INVALID_REQUEST")
	void invalidOrderBodyReturns400() throws Exception {
		gameInTrading(0);

		for (String body : new String[] {
				"{\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}",
				"{\"clientOrderId\":\" \",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}",
				"{\"clientOrderId\":\"o1\",\"side\":\"BUY\",\"quantity\":10}",
				"{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"quantity\":10}",
				"{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":0}",
				"{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":9999999999}",
				"{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\"}",
				""}) {
			order("game-1", body)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	@Test
	@DisplayName("없는 게임이면 404 GAME_NOT_FOUND")
	void orderingAnUnknownGameReturns404() throws Exception {
		order("no-such-game", "{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":1}")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
	}

	@Test
	@DisplayName("참가자가 아니면 403 NOT_IN_GAME")
	void orderingAsANonParticipantReturns403() throws Exception {
		gameInTrading(0);
		current = TestRoom.principal(99);

		order("game-1", "{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":1}")
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_IN_GAME"));
	}

	@Test
	@DisplayName("내 포트폴리오를 조회한다")
	void viewsMyPortfolio() throws Exception {
		gameInTrading(0);

		portfolio("game-1")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.cash").value(50_000_000))
				.andExpect(jsonPath("$.emergencySellsLeft").value(3));
	}

	@Test
	@DisplayName("긴급 매도가 체결되면 가격·수수료·포트폴리오를 돌려준다")
	void emergencySellReturnsPriceFeeAndPortfolio() throws Exception {
		gameInTrading(0);
		marketView.setPrice(TAESAN, 10_000L);
		order("game-1", "{\"clientOrderId\":\"o1\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}")
				.andExpect(status().isOk());
		TestRoom room = (TestRoom) rooms.get("game-1");
		ledgerPhaseListener.onPhaseStart(room, 1, Phase.PLAYBACK);
		ledgerPhaseListener.onPlaybackTick(room, 1, 1);
		marketView.setRevealedClose(TAESAN, 9_000L);

		long cashAfterBuy = 50_000_000L - 10_000L * 10 - Math.ceilDiv(10_000L * 10, 1000L);
		long feeOfSell = Math.ceilDiv(9_000L * 10, 1000L);
		long expectedCashAfterEmergencySell = cashAfterBuy + 9_000L * 10 - feeOfSell;

		emergencySell("game-1", "{\"clientOrderId\":\"e1\",\"companyCode\":\"TAESAN\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.price").value(9_000))
				.andExpect(jsonPath("$.portfolio.emergencySellsLeft").value(2))
				.andExpect(jsonPath("$.portfolio.cash").value(expectedCashAfterEmergencySell))
				.andExpect(jsonPath("$.portfolio.holdings.TAESAN").doesNotExist());
	}

	@Test
	@DisplayName("긴급 매도 body에 값이 빠지거나 공백이면 400 INVALID_REQUEST")
	void invalidEmergencySellBodyReturns400() throws Exception {
		gameInTrading(0);

		for (String body : new String[] {
				"{\"companyCode\":\"TAESAN\"}",
				"{\"clientOrderId\":\" \",\"companyCode\":\"TAESAN\"}",
				"{\"clientOrderId\":\"e1\"}",
				""}) {
			emergencySell("game-1", body)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	@Test
	@DisplayName("지켜보기 단계가 아니면 긴급 매도는 409 PHASE_CLOSED")
	void emergencySellOutsidePlaybackReturns409() throws Exception {
		gameInTrading(0);

		emergencySell("game-1", "{\"clientOrderId\":\"e1\",\"companyCode\":\"TAESAN\"}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PHASE_CLOSED"));
	}

	@Test
	@DisplayName("긴급 매도를 3번 다 쓰면 422 NO_EMERGENCY_SELL_LEFT")
	void emergencySellFailsAfterUsingAllSlotsReturns422() throws Exception {
		gameInTrading(0);
		marketView.setPrice(TAESAN, 10_000L);
		marketView.setRevealedClose(TAESAN, 10_000L);
		TestRoom room = (TestRoom) rooms.get("game-1");

		for (int i = 1; i <= 3; i++) {
			ledgerPhaseListener.onPhaseStart(room, i, Phase.TRADING);
			order("game-1", "{\"clientOrderId\":\"buy-" + i + "\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}")
					.andExpect(status().isOk());
			ledgerPhaseListener.onPhaseStart(room, i, Phase.PLAYBACK);
			ledgerPhaseListener.onPlaybackTick(room, i, 1);
			emergencySell("game-1", "{\"clientOrderId\":\"emg-" + i + "\",\"companyCode\":\"TAESAN\"}")
					.andExpect(status().isOk());
		}
		ledgerPhaseListener.onPhaseStart(room, 4, Phase.TRADING);
		order("game-1", "{\"clientOrderId\":\"buy-4\",\"companyCode\":\"TAESAN\",\"side\":\"BUY\",\"quantity\":10}")
				.andExpect(status().isOk());
		ledgerPhaseListener.onPhaseStart(room, 4, Phase.PLAYBACK);
		ledgerPhaseListener.onPlaybackTick(room, 4, 1);

		emergencySell("game-1", "{\"clientOrderId\":\"emg-4\",\"companyCode\":\"TAESAN\"}")
				.andExpect(status().isUnprocessableEntity())
				.andExpect(jsonPath("$.code").value("NO_EMERGENCY_SELL_LEFT"));
	}
}
