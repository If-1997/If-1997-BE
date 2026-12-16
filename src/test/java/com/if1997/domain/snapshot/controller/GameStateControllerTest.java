package com.if1997.domain.snapshot.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.if1997.contract.fake.FixedRoomContext;
import com.if1997.contract.fake.ZeroRoomSequence;
import com.if1997.contract.game.GameRoomLookup;
import com.if1997.contract.game.SnapshotPart;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.snapshot.service.GameStateService;
import com.if1997.global.exception.GlobalExceptionHandler;

/** GET /api/games/{gameId}/state의 실제 HTTP 경로·JSON 모양·에러 코드 변환을 확인한다 (AI 리뷰 반영). */
class GameStateControllerTest {

	private static final Instant NOW = Instant.parse("2026-12-14T06:00:00Z");
	private static final String GAME_ID = "game-1";

	/** key를 그대로 값으로 돌려주는 가짜 SnapshotPart. */
	private record EchoSnapshotPart(String key) implements SnapshotPart {

		@Override
		public Object snapshotFor(String roomId, int seat) {
			return key + "-value";
		}
	}

	private MockMvc mockMvc;
	private Principal current;

	@BeforeEach
	void setUp() {
		GameRoomLookup gameRoomLookup = gameId ->
				GAME_ID.equals(gameId) ? Optional.of(FixedRoomContext.twoPlayers()) : Optional.empty();
		Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
		GameStateService service = new GameStateService(gameRoomLookup, new ZeroRoomSequence(), clock,
				List.of(new EchoSnapshotPart("room"), new EchoSnapshotPart("loop"), new EchoSnapshotPart("market"),
						new EchoSnapshotPart("ledger"), new EchoSnapshotPart("ranking"), new EchoSnapshotPart("chat")));
		GameStateController controller = new GameStateController(service, () -> current);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private ResultActions getState(String gameId) throws Exception {
		return mockMvc.perform(get("/api/games/{gameId}/state", gameId));
	}

	private static Principal seat0() {
		return new Principal(PrincipalType.GUEST, "00000000-0000-0000-0000-000000000001", "손님1");
	}

	@Test
	@DisplayName("참가자는 room/loop/market/ledger/ranking/chat/seq/serverTime을 모두 담은 200을 받는다")
	void participantReceivesAllFieldsWithOk() throws Exception {
		current = seat0();

		getState(GAME_ID)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.room").value("room-value"))
				.andExpect(jsonPath("$.loop").value("loop-value"))
				.andExpect(jsonPath("$.market").value("market-value"))
				.andExpect(jsonPath("$.ledger").value("ledger-value"))
				.andExpect(jsonPath("$.ranking").value("ranking-value"))
				.andExpect(jsonPath("$.chat").value("chat-value"))
				.andExpect(jsonPath("$.seq").value(0))
				.andExpect(jsonPath("$.serverTime").value(NOW.toEpochMilli()));
	}

	@Test
	@DisplayName("참가자가 아니면 403 NOT_IN_GAME")
	void nonParticipantGetsForbidden() throws Exception {
		current = new Principal(PrincipalType.GUEST, "stranger", "낯선사람");

		getState(GAME_ID)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_IN_GAME"));
	}

	@Test
	@DisplayName("없는 게임이면 404 GAME_NOT_FOUND")
	void unknownGameGetsNotFound() throws Exception {
		current = seat0();

		getState("no-such-game")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
	}
}
