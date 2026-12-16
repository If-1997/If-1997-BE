package com.if1997.gateway.transport;

import com.if1997.contract.model.Principal;

/**
 * STOMP 세션의 사용자. 이름은 Principal.identityKey()라서, /user/queue 전송이 이 이름으로 사람을 찾는다.
 * 우리 Principal과 이름이 같은 java.security.Principal을 구현한다.
 */
public record GatewayUser(Principal principal) implements java.security.Principal {

	@Override
	public String getName() {
		return principal.identityKey();
	}
}
