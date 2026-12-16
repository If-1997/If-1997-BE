package com.if1997.domain.ranking.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.if1997.contract.fake.SampleGameResults;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.global.exception.GlobalExceptionHandler;

class ResultControllerTest {

	private final java.util.Map<String, GameResult> store = new java.util.HashMap<>();
	private MockMvc mockMvc;
	private Principal current;

	@BeforeEach
	void setUp() {
		ResultController controller = new ResultController(id -> java.util.Optional.ofNullable(store.get(id)), () -> current);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private ResultActions getResult(String gameId) throws Exception {
		return mockMvc.perform(get("/api/games/{gameId}/result", gameId));
	}

	@Test
	void 참가자는_최종_순위와_outcome과_시나리오와_자기_소문_진위를_받는다() throws Exception {
		GameResult sample = SampleGameResults.sample();
		store.put(SampleGameResults.GAME_ID, sample);
		current = sample.players().get(1).principal();

		getResult(SampleGameResults.GAME_ID)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.gameId").value(SampleGameResults.GAME_ID))
				.andExpect(jsonPath("$.rankings.length()").value(2))
				.andExpect(jsonPath("$.rankings[0].seat").value(0))
				.andExpect(jsonPath("$.rankings[0].nickname").value("손님1"))
				.andExpect(jsonPath("$.rankings[0].asset").value(15_000_000L))
				.andExpect(jsonPath("$.rankings[0].rank").value(1))
				.andExpect(jsonPath("$.rankings[0].outcome").value("SURVIVED"))
				.andExpect(jsonPath("$.rankings[1].outcome").value("BANKRUPT"))
				.andExpect(jsonPath("$.rankings[0].finalCash").doesNotExist())
				.andExpect(jsonPath("$.scenario.crisis").value("NORMAL"))
				.andExpect(jsonPath("$.scenario.recovery").value("FAST"))
				.andExpect(jsonPath("$.scenario.boomSector").value("EXPORT"))
				.andExpect(jsonPath("$.rumors.length()").value(1))
				.andExpect(jsonPath("$.rumors[0].turn").value(1))
				.andExpect(jsonPath("$.rumors[0].seat").value(1))
				.andExpect(jsonPath("$.rumors[0].companyCode").value("DAON"))
				.andExpect(jsonPath("$.rumors[0].direction").value("DOWN"))
				.andExpect(jsonPath("$.rumors[0].genuine").value(false));
	}

	@Test
	void 소문_진위는_요청한_사람이_받은_소문만_돌려주고_다른_사람의_소문은_보여_주지_않는다() throws Exception {
		GameResult sample = SampleGameResults.sample();
		store.put(SampleGameResults.GAME_ID, sample);
		current = sample.players().getFirst().principal();

		getResult(SampleGameResults.GAME_ID)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.rumors.length()").value(1))
				.andExpect(jsonPath("$.rumors[0].seat").value(0))
				.andExpect(jsonPath("$.rumors[0].companyCode").value("TAESAN"))
				.andExpect(jsonPath("$.rumors[0].genuine").value(true));
	}

	@Test
	void 참가자가_아니면_NOT_IN_GAME() throws Exception {
		store.put(SampleGameResults.GAME_ID, SampleGameResults.sample());
		current = new Principal(PrincipalType.GUEST, "stranger", "손님");

		getResult(SampleGameResults.GAME_ID)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_IN_GAME"));
	}

	@Test
	void 같은_id라도_회원과_손님은_다른_사람이다() throws Exception {
		GameResult sample = SampleGameResults.sample();
		store.put(SampleGameResults.GAME_ID, sample);
		current = new Principal(PrincipalType.USER, sample.players().getFirst().principal().id(), "회원");

		getResult(SampleGameResults.GAME_ID)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("NOT_IN_GAME"));
	}

	@Test
	void 결과가_없는_게임은_진행_중이든_없든_GAME_NOT_FOUND() throws Exception {
		current = SampleGameResults.sample().players().getFirst().principal();

		getResult("unknown-or-playing")
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
	}
}
