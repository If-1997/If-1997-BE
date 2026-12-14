package com.if1997.auth.dto;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/** 내 정보와 지금 들어가 있는 방(roomId, 없으면 null) — PRD GET /me. */
public record MeResponse(PrincipalType type, String id, String nickname, String roomId) {

	public static MeResponse from(Principal principal, String roomId) {
		return new MeResponse(principal.type(), principal.id(), principal.nickname(), roomId);
	}
}
