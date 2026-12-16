package com.if1997.contract.auth;

import java.net.URI;

public interface SocialIdentityClient {
	URI authorize(LoginProvider provider, String state, String nonce);
	String accountId(LoginProvider provider, String code, String state, String nonce);
}
