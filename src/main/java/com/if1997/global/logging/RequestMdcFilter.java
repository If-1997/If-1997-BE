package com.if1997.global.logging;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * REST 요청 경로의 gameId를 MDC에 채워, 그 요청 처리 중 남는 로그가 어느 판인지 바로 보이게 한다 (F15-4).
 * seat은 요청 단계에서는 싸게 구할 수 없어(원리는 장부 모듈이 방을 조회해야 알 수 있음) 여기서는 채우지 않는다.
 */
public class RequestMdcFilter extends OncePerRequestFilter {

	private static final Pattern GAME_ID_PATH = Pattern.compile("/api/games/([^/]+)");

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Matcher matcher = GAME_ID_PATH.matcher(request.getRequestURI());
		if (matcher.find()) {
			MDC.put("gameId", matcher.group(1));
		}
		try {
			chain.doFilter(request, response);
		} finally {
			MDC.remove("gameId");
		}
	}
}
