package com.if1997.infrastructure.oauth;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.auth.SocialIdentityClient;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Component
class SocialLoginClient implements SocialIdentityClient {
	private final RestClient http;
	private final GoogleOAuthClient google;
	private final NaverOAuthClient naver;
	private final Map<LoginProvider, Registration> apps;
	private final MeterRegistry registry;

	private record Registration(String id, String secret, String redirect) {
		@Override
		public String toString() {
			return "Registration[redacted]";
		}
	}

	@Autowired
	SocialLoginClient(Environment env, Clock clock, MeterRegistry registry) {
		this(env, clock, RestClient.builder().requestFactory(withTimeouts(new SimpleClientHttpRequestFactory())).build(),
				GoogleOAuthClient.googleDecoder(new SimpleClientHttpRequestFactory()), registry);
	}

	SocialLoginClient(Environment env, Clock clock, RestClient http, JwtDecoder google) {
		this(env, clock, http, google, new SimpleMeterRegistry());
	}

	SocialLoginClient(Environment env, Clock clock, RestClient http, JwtDecoder google, MeterRegistry registry) {
		this.http = http;
		this.google = new GoogleOAuthClient(google, clock);
		this.naver = new NaverOAuthClient(http);
		this.apps = Map.of(
				LoginProvider.NAVER, registration(env, "NAVER"),
				LoginProvider.GOOGLE, registration(env, "GOOGLE"));
		this.registry = registry;
		// 0으로 미리 등록해 둔다 — 안 그러면 첫 발생이 Prometheus increase()에 안 잡힌다(AI 리뷰 지적).
		for (LoginProvider provider : LoginProvider.values()) {
			for (String reason : List.of("unauthorized", "unavailable")) {
				registry.counter("social_login.failures", "provider", provider.name(), "reason", reason);
			}
		}
	}

	static SimpleClientHttpRequestFactory withTimeouts(SimpleClientHttpRequestFactory factory) {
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

	public URI authorize(LoginProvider provider, String state, String nonce) {
		Registration app = app(provider);
		var uri = UriComponentsBuilder.fromUriString(provider == LoginProvider.NAVER
				? NaverOAuthClient.AUTHORIZE : GoogleOAuthClient.AUTHORIZE)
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

	/** 제공자 토큰은 회원 식별에만 사용한다. 회원 키는 항상 (공급자, 원본 식별자)다. */
	public String accountId(LoginProvider provider, String code, String state, String nonce) {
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
			Token token = http.post().uri(provider == LoginProvider.NAVER ? NaverOAuthClient.TOKEN : GoogleOAuthClient.TOKEN)
					.contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.body(form).retrieve().body(Token.class);
			if (token == null || token.error() != null) {
				throw unauthorized(provider);
			}
			String subject = switch (provider) {
				case NAVER -> naver.subject(token.access_token());
				case GOOGLE -> google.subject(token.id_token(), app.id(), nonce);
			};
			if (subject == null || subject.isBlank() || subject.length() > 255) {
				throw unauthorized(provider);
			}
			return subject;
		} catch (HttpClientErrorException e) {
			if (e.getStatusCode().value() == 429) {
				throw unavailable(provider);
			}
			throw unauthorized(provider);
		} catch (BadJwtException e) {
			throw unauthorized(provider);
		} catch (RestClientException | JwtException e) {
			throw unavailable(provider);
		}
	}

	/**
	 * 소셜 로그인(네이버·구글) 실패율을 지표로 남긴다(F15-2, 이슈 #106). UNAUTHENTICATED는 로그인 안 된 모든
	 * 요청에 범용으로 재사용되는 코드라, api.errors 카운터(#4)만으로는 "소셜 로그인 실패"를 구분할 수 없어
	 * 전용 카운터를 둔다.
	 */
	private ApiException unauthorized(LoginProvider provider) {
		registry.counter("social_login.failures", "provider", provider.name(), "reason", "unauthorized").increment();
		return new ApiException(ErrorCode.UNAUTHENTICATED);
	}

	private ApiException unavailable(LoginProvider provider) {
		registry.counter("social_login.failures", "provider", provider.name(), "reason", "unavailable").increment();
		return new ApiException(ErrorCode.SOCIAL_LOGIN_UNAVAILABLE);
	}
}
