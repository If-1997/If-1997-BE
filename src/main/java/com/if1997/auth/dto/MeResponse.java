package com.if1997.auth.dto;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 내 정보. 지금 들어가 있는 방(PRD GET /me)은 방 모듈(3)이 조회 방법을 주면 추가한다.
 */
public record MeResponse(PrincipalType type, String id, String nickname) {

	public static MeResponse from(Principal principal) {
		return new MeResponse(principal.type(), principal.id(), principal.nickname());
	}
}
