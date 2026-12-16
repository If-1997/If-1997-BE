package com.if1997.infrastructure.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Locale;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.domain.game.service.MutableClock;
import com.if1997.global.exception.ApiException;

class GoogleOAuthClientTest {
	private final MutableClock clock = new MutableClock(Instant.now());
	private SocialLoginClient client;
	private final MockEnvironment env = new MockEnvironment();
	private MockRestServiceServer provider;
	private static final KeyPair KEY = signingKey();

	private static KeyPair signingKey() {
		try {
			var generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	@BeforeEach
	void setup() {
		for (LoginProvider p : LoginProvider.values()) {
			String prefix = p.name();
			env.setProperty(prefix + "_CLIENT_ID", "app");
			env.setProperty(prefix + "_CLIENT_SECRET", "test-only");
			env.setProperty(prefix + "_REDIRECT_URI", "http://localhost/api/auth/"
					+ prefix.toLowerCase(Locale.ROOT) + "/callback");
		}
		var builder = RestClient.builder();
		provider = MockRestServiceServer.bindTo(builder).build();
		client = new SocialLoginClient(env, clock, builder.build(),
				NimbusJwtDecoder.withPublicKey((RSAPublicKey) KEY.getPublic()).build());
	}

	private void exchange(String json) {
		provider.expect(requestTo(GoogleOAuthClient.TOKEN)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
	}

	private String signedGoogleToken(String nonce, String audience) throws Exception {
		var claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com")
				.subject("750075").audience(audience).claim("nonce", nonce)
				.issueTime(Date.from(clock.instant())).expirationTime(Date.from(clock.instant().plusSeconds(300)))
				.build();
		var token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
		token.sign(new RSASSASigner((RSAPrivateKey) KEY.getPrivate()));
		return token.serialize();
	}

	private String googleResponse(String nonce, String audience) throws Exception {
		return "{\"id_token\":\"" + signedGoogleToken(nonce, audience) + "\",\"expires_in\":300}";
	}

	@Test
	@DisplayName("구글 공개키 조회 장애는 재시도 가능한 오류로 구분한다")
	void unavailableKeysAreRetryable() {
		var builder = RestClient.builder();
		provider = MockRestServiceServer.bindTo(builder).build();
		var offline = new SocialLoginClient(env, clock, builder.build(), token -> {
			throw new org.springframework.security.oauth2.jwt.JwtException("keys unavailable");
		});
		exchange("{\"id_token\":\"test\"}");
		assertThatThrownBy(() -> offline.accountId(LoginProvider.GOOGLE, "code", "state", "nonce"))
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.errorCode())
						.isEqualTo(com.if1997.global.exception.ErrorCode.SOCIAL_LOGIN_UNAVAILABLE));
		provider.verify();
	}

	@Test
	@DisplayName("구글 ID 토큰의 nonce 또는 대상이 다르면 인증을 거절한다")
	void rejectsWrongNonceAndAudience() throws Exception {
		exchange(googleResponse("other", "app"));
		exchange(googleResponse("nonce", "other-app"));
		for (int i = 0; i < 2; i++) {
			assertThatThrownBy(() -> client.accountId(LoginProvider.GOOGLE, "test", "state", "nonce"))
					.isInstanceOf(ApiException.class);
		}
		provider.verify();
	}

	@Test
	@DisplayName("구글 공개키 요청에 연결 3초와 읽기 5초 제한을 적용하고 시간 초과 시 인증하지 않는다")
	void configuresTimeoutsOnGoogleKeyLookup() throws Exception {
		var transport = mock(SimpleClientHttpRequestFactory.class);
		var endpoint = URI.create("https://www.googleapis.com/oauth2/v3/certs");
		when(transport.createRequest(endpoint, HttpMethod.GET)).thenThrow(new SocketTimeoutException());
		var decoder = GoogleOAuthClient.googleDecoder(transport);
		String token = signedGoogleToken("nonce", "app");

		assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class)
				.hasRootCauseInstanceOf(SocketTimeoutException.class);
		verify(transport).setConnectTimeout(Duration.ofSeconds(3));
		verify(transport).setReadTimeout(Duration.ofSeconds(5));
		verify(transport).createRequest(endpoint, HttpMethod.GET);
	}

	@Test
	@DisplayName("구글 계정 선택을 요청하고 서명과 nonce 및 대상이 맞는 ID 토큰의 회원 번호를 읽는다")
	void googleChecksSignedIdentity() throws Exception {
		assertThat(client.authorize(LoginProvider.GOOGLE, "state", "nonce").getQuery())
				.contains("prompt=select_account", "nonce=nonce", "scope=openid");
		exchange(googleResponse("nonce", "app"));
		assertThat(client.accountId(LoginProvider.GOOGLE, "test", "state", "nonce")).isEqualTo("750075");
		provider.verify();
	}
}
