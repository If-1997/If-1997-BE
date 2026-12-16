package com.if1997.contract.fake;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 모듈 1 인증의 가짜 구현. 항상 같은 손님을 돌려준다.
 * 진짜 구현(SecurityContextPrincipalProvider)이 빈으로 있으므로 이 클래스는 빈이 아니다.
 * 테스트에서 필요하면 직접 만들어 쓰거나 {@code @TestConfiguration}으로 등록한다.
 */
public class FixedGuestPrincipalProvider implements CurrentPrincipalProvider {

	static final Principal FIXED_GUEST =
			new Principal(PrincipalType.GUEST, "00000000-0000-0000-0000-000000000001", "손님");

	@Override
	public Principal current() {
		return FIXED_GUEST;
	}
}
