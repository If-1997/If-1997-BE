package com.if1997.domain.auth.security;

import java.time.Duration;

import org.springframework.http.ResponseCookie;

/**
 * 로그인 쿠키. JavaScript에서 읽지 못하게(HttpOnly) 하고, 다른 사이트에서 보내는 POST에는 실리지 않게(SameSite=Lax) 한다.
 * 이름은 게이트웨이(모듈 2)가 핸드셰이크에서 같은 쿠키를 읽을 때도 쓴다.
 */
public final class AuthCookie {

	public static final String NAME = "if1997_token";

	private AuthCookie() {
	}

	static ResponseCookie issue(String token, Duration ttl, boolean secure) {
		return base(token, secure).maxAge(ttl).build();
	}

	static ResponseCookie session(String token, boolean secure) {
		return base(token, secure).build();
	}

	public static ResponseCookie expire(boolean secure) {
		return base("", secure).maxAge(Duration.ZERO).build();
	}

	private static ResponseCookie.ResponseCookieBuilder base(String value, boolean secure) {
		return builder(NAME, value, secure).path("/");
	}

	static ResponseCookie.ResponseCookieBuilder builder(String name, String value, boolean secure) {
		return ResponseCookie.from(name, value)
				.httpOnly(true)
				.secure(secure)
				.sameSite("Lax");
	}

	public static String pending(String name, String value, boolean secure, Duration ttl) {
		return builder(name, value, secure).path("/api/auth").maxAge(ttl).build().toString();
	}
}
