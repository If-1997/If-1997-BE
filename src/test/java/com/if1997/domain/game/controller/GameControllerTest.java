package com.if1997.domain.game.controller;

import static com.if1997.domain.game.service.GameLoopFixture.guest;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.if1997.contract.model.Principal;
import com.if1997.domain.game.service.GameLoopFixture;
import com.if1997.domain.room.service.Room;
import com.if1997.global.exception.GlobalExceptionHandler;

class GameControllerTest {

	private GameLoopFixture f;
	private MockMvc mockMvc;
	/** 지금 요청을 보낸 사람. */
	private Principal current = GameLoopFixture.host();

	@BeforeEach
	void setUp() {
		f = new GameLoopFixture();
		GameController controller = new GameController(f.service, () -> current);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private ResultActions start(String roomId) throws Exception {
		return mockMvc.perform(post("/api/rooms/{roomId}/start", roomId));
	}

	private ResultActions ready(String gameId, String body) throws Exception {
		return mockMvc.perform(post("/api/games/{gameId}/ready", gameId)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	/** 방장이 시작하고 사고팔기까지 넘긴 게임의 gameId. */
	private String gameInTrading() throws Exception {
		Room room = f.multiRoom(2);
		String body = start(room.roomId()).andReturn().getResponse().getContentAsString();
		f.finishNews();
		return JsonPath.read(body, "$.gameId");
	}

	@Test
	void 시작하면_gameId를_돌려준다() throws Exception {
		Room room = f.multiRoom(2);

		start(room.roomId())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.gameId").isNotEmpty());
	}

	@Test
	void 방장이_아닌_사람이_시작하면_403_NOT_HOST() throws Exception {
		Room room = f.multiRoom(2);
		current = guest("1");

		start(room.roomId())
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_HOST"));
	}

	@Test
	void 같이_하기_1명이면_409_NOT_ENOUGH_PLAYERS() throws Exception {
		Room room = f.multiRoom(1);

		start(room.roomId())
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NOT_ENOUGH_PLAYERS"));
	}

	@Test
	void 준비_완료는_204로_응답한다() throws Exception {
		String gameId = gameInTrading();

		ready(gameId, "{\"requestId\":\"r1\",\"turn\":1,\"ready\":true}")
				.andExpect(status().isNoContent())
				.andExpect(content().string(""));
	}

	@Test
	void 사고팔기가_아닐_때_준비_완료는_409_PHASE_CLOSED() throws Exception {
		Room room = f.multiRoom(2);
		String gameId = JsonPath.read(start(room.roomId()).andReturn().getResponse().getContentAsString(),
				"$.gameId");

		ready(gameId, "{\"requestId\":\"r1\",\"turn\":1,\"ready\":true}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("PHASE_CLOSED"))
				.andExpect(jsonPath("$.message").value("지금은 준비 완료를 누를 수 없습니다."));
	}

	@Test
	void 준비_완료_body에_값이_빠지거나_잘못되면_400_INVALID_REQUEST() throws Exception {
		String gameId = gameInTrading();
		String tooLong = "x".repeat(GameController.MAX_REQUEST_ID_LENGTH + 1);

		for (String body : new String[] {
				"{\"turn\":1,\"ready\":true}",
				"{\"requestId\":\" \",\"turn\":1,\"ready\":true}",
				"{\"requestId\":\"" + tooLong + "\",\"turn\":1,\"ready\":true}",
				"{\"requestId\":\"r1\",\"ready\":true}",
				"{\"requestId\":\"r1\",\"turn\":1}",
				"{\"requestId\":\"r1\",\"turn\":1,\"ready\":\"yes\"}",
				""}) {
			ready(gameId, body)
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
		}
	}

	@Test
	void 없는_게임이면_404_GAME_NOT_FOUND() throws Exception {
		ready("no-such-game", "{\"requestId\":\"r1\",\"turn\":1,\"ready\":true}")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
	}

	@Test
	void 참가자가_아니면_403_NOT_IN_GAME() throws Exception {
		String gameId = gameInTrading();
		current = guest("stranger");

		ready(gameId, "{\"requestId\":\"r1\",\"turn\":1,\"ready\":true}")
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_IN_GAME"));
	}
}
