package com.if1997.infrastructure.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.if1997.contract.auth.LoginProvider;

class NaverOAuthClientTest {
	@Test
	@DisplayName("네이버 토큰 교환 후 중첩된 회원 번호를 읽고 미지의 필드를 무시한다")
	void readsNestedSubject() {
		var env = new MockEnvironment().withProperty("NAVER_CLIENT_ID", "app")
				.withProperty("NAVER_CLIENT_SECRET", "test-only")
				.withProperty("NAVER_REDIRECT_URI", "http://localhost/api/auth/naver/callback");
		var builder = RestClient.builder();
		var provider = MockRestServiceServer.bindTo(builder).build();
		var client = new SocialLoginClient(env, java.time.Clock.systemUTC(), builder.build(), null);
		assertThat(client.authorize(LoginProvider.NAVER, "state", "nonce").getQuery())
				.contains("auth_type=reauthenticate");
		provider.expect(requestTo(NaverOAuthClient.TOKEN)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess("{\"access_token\":\"naver-test\",\"refresh_token\":\"unused\"}", MediaType.APPLICATION_JSON));
		provider.expect(requestTo("https://openapi.naver.com/v1/nid/me"))
				.andExpect(header("Authorization", "Bearer naver-test"))
				.andRespond(withSuccess("""
						{"resultcode":"00","message":"success","response":{"id":"750075","nickname":"ignored"}}
						""", MediaType.APPLICATION_JSON));
		assertThat(client.accountId(LoginProvider.NAVER, "code", "state", "nonce")).isEqualTo("750075");
		provider.verify();
	}
}
