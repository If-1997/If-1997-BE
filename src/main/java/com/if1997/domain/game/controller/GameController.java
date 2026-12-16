package com.if1997.domain.game.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.domain.game.dto.request.ReadyRequest;
import com.if1997.domain.game.dto.request.SpeedRequest;
import com.if1997.domain.game.dto.response.StartGameResponse;
import com.if1997.domain.game.service.GameLoopService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;
import com.if1997.global.web.GameActivityRequest;

@RestController
public class GameController {

	/** 요청 ID를 게임이 끝날 때까지 메모리에 두므로 길이를 제한한다. UUID(36자)가 넉넉히 들어간다. */
	static final int MAX_REQUEST_ID_LENGTH = 64;

	private final GameLoopService gameLoopService;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public GameController(GameLoopService gameLoopService, CurrentPrincipalProvider currentPrincipalProvider) {
		this.gameLoopService = gameLoopService;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	@PostMapping("/api/rooms/{roomId}/start")
	public StartGameResponse start(@PathVariable("roomId") String roomId) {
		return new StartGameResponse(gameLoopService.start(currentPrincipalProvider.current(), roomId));
	}

	@PostMapping("/api/games/{gameId}/ready")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void ready(@PathVariable("gameId") String gameId, @RequestBody ReadyRequest request,
			HttpServletRequest http) {
		if (request.requestId() == null || request.requestId().isBlank()
				|| request.requestId().length() > MAX_REQUEST_ID_LENGTH) {
			throw new ApiException(ErrorCode.INVALID_REQUEST,
					"requestId는 1~" + MAX_REQUEST_ID_LENGTH + "자여야 합니다.");
		}
		if (request.turn() == null || request.ready() == null) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "turn과 ready가 필요합니다.");
		}
		if (!gameLoopService.ready(currentPrincipalProvider.current(), gameId, request.requestId(), request.turn(),
				request.ready())) {
			GameActivityRequest.markUnchanged(http);
		}
	}

	@PostMapping("/api/games/{gameId}/speed")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void speed(@PathVariable("gameId") String gameId, @RequestBody SpeedRequest request,
			HttpServletRequest http) {
		if (request.requestId() == null || request.requestId().isBlank()
				|| request.requestId().length() > MAX_REQUEST_ID_LENGTH || request.speed() == null
				|| !request.speed().isIntegralNumber() || !request.speed().canConvertToInt()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		if (!gameLoopService.changeSpeed(currentPrincipalProvider.current(), gameId, request.requestId(),
				request.speed().intValue())) {
			GameActivityRequest.markUnchanged(http);
		}
	}
}
