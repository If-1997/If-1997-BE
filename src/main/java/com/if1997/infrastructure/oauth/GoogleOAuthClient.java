package com.if1997.infrastructure.oauth;

import java.time.Clock;
import java.util.List;
import java.util.Set;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

final class GoogleOAuthClient {
	static final String AUTHORIZE = "https://accounts.google.com/o/oauth2/v2/auth";
	static final String TOKEN = "https://oauth2.googleapis.com/token";
	private static final Set<String> GOOGLE_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
	private final JwtDecoder google;
	private final Clock clock;

	GoogleOAuthClient(JwtDecoder google, Clock clock) {
		this.google = google;
		this.clock = clock;
	}

	// Spring Security 7.2의 JWK 빌더는 HTTP 통신 설정을 RestOperations로만 받는다.
	static JwtDecoder googleDecoder(SimpleClientHttpRequestFactory factory) {
		return NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
				.restOperations(new RestTemplate(SocialLoginClient.withTimeouts(factory))).build();
	}

	String subject(String token, String clientId, String nonce) {
		if (token == null || token.isBlank() || nonce == null || nonce.isBlank()) {
			throw unauthorized();
		}
		// 게임용 JWT와 다른 검증기를 사용한다. Google 공개키로 서명 검증 후 요청과 대조한다.
		var jwt = google.decode(token);
		String issuer = jwt.getClaimAsString("iss");
		String presenter = jwt.getClaimAsString("azp");
		if (issuer == null || !GOOGLE_ISSUERS.contains(issuer)
				|| !List.of(clientId).equals(jwt.getAudience())
				|| (presenter != null && !clientId.equals(presenter))
				|| jwt.getExpiresAt() == null || !clock.instant().isBefore(jwt.getExpiresAt())
				|| !nonce.equals(jwt.getClaimAsString("nonce"))) {
			throw unauthorized();
		}
		return jwt.getSubject();
	}

	private static ApiException unauthorized() {
		return new ApiException(ErrorCode.UNAUTHENTICATED);
	}
}
