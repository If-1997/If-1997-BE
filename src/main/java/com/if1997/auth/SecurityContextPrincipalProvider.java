package com.if1997.auth;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.contract.model.Principal;

/**
 * 모듈 1 인증의 진짜 구현. JwtAuthenticationFilter가 넣어 둔 로그인 정보에서 지금 요청한 사람을 꺼낸다.
 * 로그인이 필요한 요청은 SecurityConfig가 먼저 막으므로, 거기를 지난 요청에서는 항상 값이 있다.
 */
@Component
public class SecurityContextPrincipalProvider implements CurrentPrincipalProvider {

	@Override
	public Principal current() {
		return find().orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
	}

	/** 로그인하지 않은 요청이면 비어 있다. */
	Optional<Principal> find() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof Principal principal) {
			return Optional.of(principal);
		}
		return Optional.empty();
	}
}
