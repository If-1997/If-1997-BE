package com.if1997.domain.snapshot.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.domain.snapshot.dto.response.GameStateResponse;
import com.if1997.domain.snapshot.service.GameStateService;

@RestController
@RequestMapping("/api/games")
public class GameStateController {

	private final GameStateService gameStateService;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public GameStateController(GameStateService gameStateService, CurrentPrincipalProvider currentPrincipalProvider) {
		this.gameStateService = gameStateService;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	/** 새로고침 복구 (F12-1): 3·4·6·8·9·11의 지금 상태를 한 번에 돌려준다. */
	@GetMapping("/{gameId}/state")
	public GameStateResponse state(@PathVariable("gameId") String gameId) {
		return gameStateService.stateOf(currentPrincipalProvider.current(), gameId);
	}
}
