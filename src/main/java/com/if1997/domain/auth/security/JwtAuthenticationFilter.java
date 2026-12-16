package com.if1997.domain.auth.security;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.if1997.contract.member.MemberOperationGuard;

/**
 * 쿠키의 JWT를 읽어 이 요청의 로그인 정보로 넣는다. 쿠키가 없거나 읽을 수 없으면 아무것도 하지 않고 넘긴다.
 * 로그인이 필요한 요청을 막는 일은 SecurityConfig의 규칙이 맡는다.
 * 빈으로 등록하지 않는다. 빈이면 Spring Boot가 필터를 한 번 더 등록한다.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

	private final JwtService jwtService;

	private final MemberOperationGuard guard;

	public JwtAuthenticationFilter(JwtService jwtService, MemberOperationGuard guard) {
		this.guard = guard;
		this.jwtService = jwtService;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		var session = tokenOf(request).flatMap(jwtService::authenticate).orElse(null);
		String path = request.getRequestURI().substring(request.getContextPath().length());
		if (session != null && request.getMethod().equals("POST")
				&& (path.equals("/api/rooms") || path.matches("/api/rooms/by-code/[^/]+/join"))) {
			// 방에 배정되기 직전에 계정 변경이 끝났다면 새 이름과 세션 유효성을 다시 읽는다.
			try (var ignored = guard.acquire(session.principal().id())) {
				proceed(request, response, chain, session);
			}
			return;
		}
		proceed(request, response, chain, session);
	}

	private void proceed(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
			LoginSession session) throws ServletException, IOException {
		if (session != null && jwtService.active(session)) {
			var principal = session.principal();
			SecurityContext context = SecurityContextHolder.createEmptyContext();
			var authentication = UsernamePasswordAuthenticationToken.authenticated(
					principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + principal.type().name())));
			authentication.setDetails(session);
			context.setAuthentication(authentication);
			SecurityContextHolder.setContext(context);
		}
		chain.doFilter(request, response);
	}

	private static Optional<String> tokenOf(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return Optional.empty();
		}
		return Arrays.stream(cookies)
				.filter(cookie -> AuthCookie.NAME.equals(cookie.getName()))
				.map(Cookie::getValue)
				.findFirst();
	}
}
