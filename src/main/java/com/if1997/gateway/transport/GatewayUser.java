package com.if1997.gateway.transport;

import com.if1997.contract.model.Principal;

/**
 * STOMP 세션의 사용자. 개인 큐도 같은 사람의 다른 방으로 전달되지 않도록 방별 이름을 쓴다.
 * 우리 Principal과 이름이 같은 java.security.Principal을 구현한다.
 */
public record GatewayUser(Principal principal, String roomId) implements java.security.Principal {

	@Override
	public String getName() {
		return roomId == null ? principal.identityKey() : destinationName(principal.identityKey(), roomId);
	}

	static String destinationName(String identityKey, String roomId) {
		return identityKey + "@" + roomId;
	}
}
