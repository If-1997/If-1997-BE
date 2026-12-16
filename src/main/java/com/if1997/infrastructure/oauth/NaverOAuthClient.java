package com.if1997.infrastructure.oauth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.web.client.RestClient;

import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

final class NaverOAuthClient {
	static final String AUTHORIZE = "https://nid.naver.com/oauth2.0/authorize";
	static final String TOKEN = "https://nid.naver.com/oauth2.0/token";
	private final RestClient http;

	NaverOAuthClient(RestClient http) {
		this.http = http;
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record NaverAccount(String resultcode, NaverProfile response) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record NaverProfile(String id) {
	}

	private <T> T profile(String url, String token, Class<T> type) {
		if (token == null || token.isBlank()) {
			throw unauthorized();
		}
		return http.get().uri(url).headers(h -> h.setBearerAuth(token)).retrieve().body(type);
	}

	String subject(String access) {
		var data = profile("https://openapi.naver.com/v1/nid/me", access, NaverAccount.class);
		if (data == null || !"00".equals(data.resultcode()) || data.response() == null) {
			throw unauthorized();
		}
		return data.response().id();
	}

	private static ApiException unauthorized() {
		return new ApiException(ErrorCode.UNAUTHENTICATED);
	}
}
