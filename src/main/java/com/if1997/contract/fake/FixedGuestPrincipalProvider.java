package com.if1997.contract.fake;

import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * 모듈 1 인증의 가짜 구현. 항상 같은 손님을 돌려준다.
 * 진짜 구현(SecurityContextPrincipalProvider)이 생겼으므로 기본으로는 켜지지 않는다.
 * 로그인 없이 다른 모듈을 확인하고 싶을 때만 fake-auth 프로파일로 켜며, 그때는 이쪽이 우선한다.
 * 보안 설정은 그대로라서 로그인이 필요한 요청은 여전히 쿠키가 있어야 통과한다.
 */
@Component
@Primary
@Profile("fake-auth")
public class FixedGuestPrincipalProvider implements CurrentPrincipalProvider {

	static final Principal FIXED_GUEST =
			new Principal(PrincipalType.GUEST, "00000000-0000-0000-0000-000000000001", "손님");

	@Override
	public Principal current() {
		return FIXED_GUEST;
	}
}
