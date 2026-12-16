package com.if1997.domain.auth.dto.response;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 내 정보와 지금 들어가 있는 방 (PRD GET /me).
 * 방이 없으면 roomId, gameId, mode가 모두 null이다. 대기실이면 gameId만 null이고, 게임 중일 때만 gameId가 있다.
 * 클라이언트는 이 값으로 진행 중인 게임을 이어서 할지(GET /games/{gameId}/state) 새로 시작할지 고르게 한다.
 */
public record MeResponse(PrincipalType type, String id, String nickname, String roomId, String gameId,
		GameMode mode) {

	/** 어느 방에도 없는 사람. */
	public static MeResponse from(Principal principal) {
		return inRoom(principal, null, null, null);
	}

	public static MeResponse inRoom(Principal principal, String roomId, String gameId, GameMode mode) {
		return new MeResponse(principal.type(), principal.id(), principal.nickname(), roomId, gameId, mode);
	}
}
