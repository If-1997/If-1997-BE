package com.if1997.auth;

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
		@DefaultValue("1d") Duration tokenTtl) {
}
