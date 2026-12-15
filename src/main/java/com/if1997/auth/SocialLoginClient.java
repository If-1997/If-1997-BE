package com.if1997.auth;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;

@Component
class SocialLoginClient {
	private static final Set<String> GOOGLE_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
	private final RestClient http;
	private final JwtDecoder google;
	private final Clock clock;
	private final Map<LoginProvider, Registration> apps;

	private record Registration(String id, String secret, String redirect) {
		@Override
		public String toString() {
			return "Registration[redacted]";
		}
	}

	@Autowired
	SocialLoginClient(Environment env, Clock clock) {
		this(env, clock, RestClient.builder().requestFactory(withTimeouts(new SimpleClientHttpRequestFactory())).build(),
				googleDecoder(new SimpleClientHttpRequestFactory()));
	}

	// Spring Security 7.2의 JWK 빌더는 HTTP 통신 설정을 RestOperations로만 받는다.
	static JwtDecoder googleDecoder(SimpleClientHttpRequestFactory factory) {
		return NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
				.restOperations(new RestTemplate(withTimeouts(factory))).build();
	}

	SocialLoginClient(Environment env, Clock clock, RestClient http, JwtDecoder google) {
		this.http = http;
		this.google = google;
		this.clock = clock;
		this.apps = Map.of(
				LoginProvider.NAVER, registration(env, "NAVER"),
				LoginProvider.GOOGLE, registration(env, "GOOGLE"));
	}

	private static SimpleClientHttpRequestFactory withTimeouts(SimpleClientHttpRequestFactory factory) {
		factory.setConnectTimeout(Duration.ofSeconds(3));
		factory.setReadTimeout(Duration.ofSeconds(5));
		return factory;
	}

	private static Registration registration(Environment env, String provider) {
		return new Registration(env.getProperty(provider + "_CLIENT_ID", ""), env.getProperty(provider + "_CLIENT_SECRET", ""),
				env.getProperty(provider + "_REDIRECT_URI", ""));
	}

	private Registration app(LoginProvider provider) {
		Registration app = apps.get(provider);
		if (app.id().isBlank() || app.redirect().isBlank() || app.secret().isBlank()) {
			throw new ApiException(ErrorCode.SOCIAL_LOGIN_UNAVAILABLE);
		}
		return app;
	}

	URI authorize(LoginProvider provider, String state, String nonce) {
		Registration app = app(provider);
		var uri = UriComponentsBuilder.fromUriString(provider.authorizationUrl)
				.queryParam("client_id", app.id()).queryParam("redirect_uri", app.redirect())
				.queryParam("response_type", "code").queryParam("state", state);
		switch (provider) {
			case NAVER -> uri.queryParam("auth_type", "reauthenticate");
			case GOOGLE -> uri.queryParam("prompt", "select_account")
					.queryParam("scope", "openid").queryParam("nonce", nonce);
		}
		return uri.build().encode().toUri();
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record Token(String access_token, String id_token, String error) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record NaverAccount(String resultcode, NaverProfile response) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record NaverProfile(String id) {
	}

	/** 제공자 토큰은 회원 식별에만 사용한다. 회원 키는 항상 (공급자, 원본 식별자)다. */
	String accountId(LoginProvider provider, String code, String state, String nonce) {
		Registration app = app(provider);
		var form = new LinkedMultiValueMap<String, String>();
		form.add("grant_type", "authorization_code");
		form.add("client_id", app.id());
		form.add("redirect_uri", app.redirect());
		form.add("code", code);
		if (provider == LoginProvider.NAVER) {
			form.add("state", state);
		}
		form.add("client_secret", app.secret());
		try {
			Token token = http.post().uri(provider.tokenUrl)
					.contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.body(form).retrieve().body(Token.class);
			if (token == null || token.error() != null) {
				throw unauthorized();
			}
			String subject = switch (provider) {
				case NAVER -> naverId(token.access_token());
				case GOOGLE -> googleId(token.id_token(), app.id(), nonce);
			};
			if (subject == null || subject.isBlank() || subject.length() > 255) {
				throw unauthorized();
			}
			return subject;
		} catch (HttpClientErrorException e) {
			if (e.getStatusCode().value() == 429) {
				throw new ApiException(ErrorCode.SOCIAL_LOGIN_UNAVAILABLE);
			}
			throw unauthorized();
		} catch (BadJwtException e) {
			throw unauthorized();
		} catch (RestClientException | JwtException e) {
			throw new ApiException(ErrorCode.SOCIAL_LOGIN_UNAVAILABLE);
		}
	}

	private <T> T profile(String url, String token, Class<T> type) {
		if (token == null || token.isBlank()) {
			throw unauthorized();
		}
		return http.get().uri(url).headers(h -> h.setBearerAuth(token)).retrieve().body(type);
	}

	private String naverId(String access) {
		var data = profile("https://openapi.naver.com/v1/nid/me", access, NaverAccount.class);
		if (data == null || !"00".equals(data.resultcode()) || data.response() == null) {
			throw unauthorized();
		}
		return data.response().id();
	}

	private String googleId(String token, String clientId, String nonce) {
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
