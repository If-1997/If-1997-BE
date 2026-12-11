package com.if1997.contract.fake;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 모듈 1 인증의 가짜 구현. 항상 같은 손님을 돌려준다.
 * 손님 토큰(F1-1)이 들어오면 JWT에서 Principal을 읽는 구현으로 바꾼다.
 */
@Component
@Profile("fake")
public class FixedGuestPrincipalProvider implements CurrentPrincipalProvider {

	static final Principal FIXED_GUEST =
			new Principal(PrincipalType.GUEST, "00000000-0000-0000-0000-000000000001", "손님");

	@Override
	public Principal current() {
		return FIXED_GUEST;
	}
}
