package com.if1997.domain.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.member.AccountChangePlan.Operation;
import com.if1997.contract.member.MemberAccountReader;
import com.if1997.contract.member.MemberAccountWriter;
import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.contract.member.VerifiedAccountChange;
import com.if1997.contract.model.Principal;

@SpringBootTest
@ActiveProfiles("test")
class MemberOperationGuardIntegrationTest {
	@Autowired MemberOperationGuard guard;
	@Autowired JwtService jwt;
	@Autowired MemberAccountWriter writer;
	@Autowired MemberAccountReader reader;

	@Test
	@DisplayName("입장 요청이 회원 잠금을 기다리는 동안 닉네임이 바뀌면 변경된 이름으로 입장한다")
	void readsCurrentNameAfterWaiting() throws Exception {
		var user = writer.findOrCreate(LoginProvider.GOOGLE, "guard-rename", "가을안개");
		checkWaitingRequest(user, "/api/rooms/by-code/ABC234/join", () ->
				writer.rename(Long.parseLong(user.id()), "가을바람"), "가을바람");
	}

	@Test
	@DisplayName("방 생성 직전에 다른 회원으로 통합된 세션은 잠금을 얻은 뒤 거부된다")
	void mergedSessionLosesAccess() throws Exception {
		var owner = writer.findOrCreate(LoginProvider.GOOGLE, "guard-main", "겨울안개");
		var source = writer.findOrCreate(LoginProvider.NAVER, "guard-source", "봄안개");
		var proof = new VerifiedAccountChange(LoginProvider.GOOGLE, "guard-main",
				LoginProvider.NAVER, "guard-source", Operation.LINK);
		var plan = writer.prepare(proof, source, owner);
		checkWaitingRequest(source, "/api/rooms", () ->
				writer.apply(owner, plan, null, () -> {}), null, owner.id());
		assertThat(reader.find(LoginProvider.NAVER, "guard-source")).contains(owner);
	}

	@Test
	@DisplayName("방 생성 중 예외를 그대로 전파하고 회원 잠금을 해제한다")
	void propagatesCheckedFailure() throws Exception {
		var user = writer.findOrCreate(LoginProvider.GOOGLE, "guard-error", "달빛안개");
		var filter = new JwtAuthenticationFilter(jwt, guard);
		var request = request(user, "/api/rooms");
		try {
			assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
				throw new ServletException("예외 전파");
			})).isInstanceOf(ServletException.class).hasMessage("예외 전파");
		} finally {
			SecurityContextHolder.clearContext();
		}
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			assertThat(executor.submit(() -> {
				try (var ignored = guard.acquire(user.id())) {
					return true;
				}
			}).get(3, TimeUnit.SECONDS)).isTrue();
		}
	}

	private MockHttpServletRequest request(Principal user, String path) {
		var request = new MockHttpServletRequest("POST", path);
		request.setCookies(new Cookie(AuthCookie.NAME, jwt.issue(user)));
		return request;
	}

	private void checkWaitingRequest(Principal user, String path, Runnable change, String expected, String... other)
			throws Exception {
		var waiting = new CountDownLatch(1);
		MemberOperationGuard observed = (first, second) -> {
			waiting.countDown();
			return guard.acquire(first, second);
		};
		var filter = new JwtAuthenticationFilter(jwt, observed);
		var request = request(user, path);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			java.util.concurrent.Future<String> result;
			try (var ignored = guard.acquire(user.id(), other.length == 0 ? user.id() : other[0])) {
				result = executor.submit(() -> {
					try {
						filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
						var auth = SecurityContextHolder.getContext().getAuthentication();
						return auth == null ? null : ((Principal) auth.getPrincipal()).nickname();
					} finally {
						SecurityContextHolder.clearContext();
					}
				});
				assertThat(waiting.await(3, TimeUnit.SECONDS)).isTrue();
				assertThatThrownBy(() -> result.get(50, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
				change.run();
			}
			assertThat(result.get(3, TimeUnit.SECONDS)).isEqualTo(expected);
		}
	}
}
