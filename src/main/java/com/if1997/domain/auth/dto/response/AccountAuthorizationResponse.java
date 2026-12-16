package com.if1997.domain.auth.dto.response;

import java.net.URI;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan.Operation;

public record AccountAuthorizationResponse(URI authorizationUrl) {
	public record Preview(Operation operation, LoginProvider provider, String sourceNickname, String confirmation) {}
}
