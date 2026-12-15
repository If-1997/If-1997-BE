package com.if1997.auth;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;

enum LoginProvider {
	NAVER("https://nid.naver.com/oauth2.0/authorize", "https://nid.naver.com/oauth2.0/token"),
	GOOGLE("https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token");

	final String authorizationUrl;
	final String tokenUrl;

	LoginProvider(String authorizationUrl, String tokenUrl) {
		this.authorizationUrl = authorizationUrl;
		this.tokenUrl = tokenUrl;
	}

	static LoginProvider fromPath(String path) {
		return switch (path) {
			case "naver" -> NAVER;
			case "google" -> GOOGLE;
			default -> throw new ApiException(ErrorCode.INVALID_REQUEST);
		};
	}
}
