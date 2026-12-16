package com.if1997.domain.auth.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * if1997.auth.* 설정.
 * jwtSecret은 환경 변수 JWT_SECRET으로 넣는다. cookieSecure는 https가 아닌 로컬에서만 끈다.
 */
@ConfigurationProperties(prefix = "if1997.auth")
public record AuthProperties(
		String jwtSecret,
		@DefaultValue("true") boolean cookieSecure,
		@DefaultValue("1d") Duration tokenTtl,
		@DefaultValue("10000") int maxGuestSessions,
		@DefaultValue("10000") int maxMemberSessions,
		@DefaultValue("1000") int maxPendingLogins) {
	public AuthProperties {
		if (maxGuestSessions < 1 || maxMemberSessions < 1 || maxPendingLogins < 1) {
			throw new IllegalArgumentException("로그인 수 상한은 양수여야 합니다.");
		}
	}
}
