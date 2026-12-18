package com.if1997.domain.auth.security;

import java.io.IOException;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.if1997.contract.member.MemberOperationGuard;
import com.if1997.global.exception.ErrorCode;

/**
 * 요청마다 쿠키의 JWT로 누구인지 확인하는 보안 설정.
 *
 * CSRF 보호는 끈다. 로그인 쿠키가 SameSite=Lax라서 다른 사이트가 보내는 POST에는 쿠키가 실리지 않고,
 * 프론트와 API는 같은 도메인(Nginx 뒤)에 둔다는 전제다 (PRD "WebSocket 인증").
 * 그래서 CORS 설정도 두지 않는다. 로컬에서는 FE 개발 서버가 /api와 /ws를 프록시해야 쿠키가 간다.
 */
@Configuration
public class SecurityConfig {

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwtService,
			MemberOperationGuard guard) throws Exception {
		http
				.csrf(csrf -> csrf.disable())
				.formLogin(form -> form.disable())
				.httpBasic(basic -> basic.disable())
				.logout(logout -> logout.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						// PRD API 표에서 "누구나"인 요청
						.requestMatchers(HttpMethod.POST, "/api/auth/guest",
								"/api/auth/naver/signup", "/api/auth/google/signup").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/auth/naver/login", "/api/auth/naver/callback",
								"/api/auth/google/login", "/api/auth/google/callback").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/rooms/by-code/*").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/companies", "/api/leaderboard", "/api/auth/nickname").permitAll()
						// WebSocket 핸드셰이크는 게이트웨이(모듈 2)가 쿠키로 직접 확인한다.
						.requestMatchers("/ws/**").permitAll()
						// 처리 중 난 오류가 /error로 넘어갈 때 401로 바뀌지 않게 연다.
						.requestMatchers("/error").permitAll()
						// 모니터링(모듈 15). health·prometheus만 연다(application.properties의 노출 범위와 짝을 맞춤).
						// app이 호스트에 포트를 안 열어 외부에서는 어차피 못 닿지만, 방어적으로 이중으로 막는다.
						.requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/prometheus").permitAll()
						.anyRequest().authenticated())
				.exceptionHandling(handling -> handling
						.authenticationEntryPoint((request, response, exception) ->
								writeError(response, ErrorCode.UNAUTHENTICATED)))
				.addFilterBefore(new JwtAuthenticationFilter(jwtService, guard), UsernamePasswordAuthenticationFilter.class)
				// 누구의 요청인지 알아야 하므로 JWT 필터 뒤에 둔다.
				.addFilterAfter(new AuthCookieRenewalFilter(jwtService), JwtAuthenticationFilter.class);
		return http.build();
	}

	/** GlobalExceptionHandler는 컨트롤러 안의 예외만 잡으므로, 필터 단계의 거절은 같은 모양으로 직접 쓴다. */
	private static void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
		response.setStatus(errorCode.status().value());
		response.setContentType("application/json;charset=UTF-8");
		response.getWriter().write(
				"{\"code\":\"" + errorCode.name() + "\",\"message\":\"" + errorCode.defaultMessage() + "\"}");
	}
}
