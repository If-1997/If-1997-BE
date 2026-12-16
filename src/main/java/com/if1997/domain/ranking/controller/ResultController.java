package com.if1997.domain.ranking.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.result.GameResultView;
import com.if1997.domain.ranking.dto.response.GameResultResponse;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@RestController
@RequestMapping("/api/games")
public class ResultController {

	private final GameResultView gameResultView;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public ResultController(GameResultView gameResultView, CurrentPrincipalProvider currentPrincipalProvider) {
		this.gameResultView = gameResultView;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	/**
	 * 최종 결과 (F9-2). 10턴을 끝까지 마친 게임만 결과가 있다.
	 * 게임이 없거나, 아직 진행 중이거나, 중단됐으면 GAME_NOT_FOUND라서 끝나기 전에는 시나리오와 소문 진위가 나가지 않는다.
	 * 그 판의 참가자가 아니면 NOT_IN_GAME. 소문 진위는 요청한 사람이 받은 소문만 돌려준다.
	 */
	@GetMapping("/{gameId}/result")
	public GameResultResponse result(@PathVariable("gameId") String gameId) {
		GameResult result = gameResultView.result(gameId)
				.orElseThrow(() -> new ApiException(ErrorCode.GAME_NOT_FOUND));
		String requester = currentPrincipalProvider.current().identityKey();
		PlayerResult me = result.players().stream()
				.filter(player -> player.principal().identityKey().equals(requester))
				.findFirst()
				.orElseThrow(() -> new ApiException(ErrorCode.NOT_IN_GAME));
		return GameResultResponse.from(result, me.seat());
	}
}
