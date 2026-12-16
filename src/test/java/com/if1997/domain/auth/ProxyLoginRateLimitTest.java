package com.if1997.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

/** 실제 Tomcat을 거쳐 컨트롤러가 보는 접속 주소와 로그인 한도를 함께 검증한다. */
class ProxyLoginRateLimitTest {

	private static int login(int port, String address) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/guest"))
				.header("X-Forwarded-For", address)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("""
						{"nickname":"접속검증"}
						"""))
				.build();
		try (var client = HttpClient.newHttpClient()) {
			return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
		}
	}

	private static void exhaust(int port, String address) throws Exception {
		for (int i = 0; i < 100; i++) {
			int status = login(port, address);
			if (status == 429) return;
			assertThat(status).isEqualTo(200);
		}
		throw new AssertionError("게스트 요청 제한이 적용되지 않음");
	}

	@Nested
	@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
			properties = "TRUSTED_PROXY_CIDR=127.0.0.1/32")
	@ActiveProfiles({ "test", "proxy" })
	class Trusted {
		@Test
		@DisplayName("지정한 프록시를 통해 접속한 두 사용자의 로그인 한도를 분리한다")
		void separatesUsersBehindProxy(@LocalServerPort int port) throws Exception {
			exhaust(port, "192.0.2.1");
			assertThat(login(port, "192.0.2.1")).isEqualTo(429);
			assertThat(login(port, "192.0.2.2")).isEqualTo(200);
		}
	}

	@Nested
	@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
			properties = "TRUSTED_PROXY_CIDR=192.0.2.10/32")
	@ActiveProfiles({ "test", "proxy" })
	class Untrusted {
		@Test
		@DisplayName("신뢰 범위 밖에서 전달한 헤더는 무시하고 실제 접속 주소의 제한을 적용한다")
		void ignoresHeadersFromOtherPeers(@LocalServerPort int port) throws Exception {
			exhaust(port, "127.0.0.1");
			assertThat(login(port, "192.0.2.1")).isEqualTo(429);
		}
	}
}
