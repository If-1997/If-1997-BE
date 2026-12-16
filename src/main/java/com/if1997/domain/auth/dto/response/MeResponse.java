package com.if1997.domain.auth.dto.response;

import com.if1997.contract.game.PlayerActivityView.Activity;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/** 배정이 없으면 null, 대기실이면 gameId만 null이다. 기존 단일 방 필드는 함께 하기를 우선한다. */
public record MeResponse(PrincipalType type, String id, String nickname, String roomId, String gameId,
		GameMode mode, Activity single, Activity multi) {

	public static MeResponse from(Principal principal, Activity single, Activity multi) {
		Activity current = multi != null ? multi : single;
		return new MeResponse(principal.type(), principal.id(), principal.nickname(),
				current == null ? null : current.roomId(), current == null ? null : current.gameId(),
				current == null ? null : current.mode(), single, multi);
	}
}
