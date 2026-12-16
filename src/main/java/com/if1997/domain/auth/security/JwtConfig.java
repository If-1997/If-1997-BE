package com.if1997.domain.auth.security;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.if1997.domain.auth.config.AuthProperties;

/**
 * 같은 비밀키로 서명(HS256)하고 검증한다. 비밀키가 비었거나 짧으면 서버가 뜨지 않는다.
 * JwtDecoder 빈이 있으면 Spring Boot가 임시 비밀번호 사용자를 만들지 않는다.
 */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
public class JwtConfig {

	/** HS256은 256비트(32바이트) 이상의 키를 써야 안전하다. */
	static final int MIN_SECRET_BYTES = 32;

	@Bean
	public JwtEncoder jwtEncoder(AuthProperties properties) {
		return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey(properties.jwtSecret())));
	}

	@Bean
	public JwtDecoder jwtDecoder(AuthProperties properties) {
		return NimbusJwtDecoder.withSecretKey(secretKey(properties.jwtSecret()))
				.macAlgorithm(MacAlgorithm.HS256)
				.build();
	}

	static SecretKey secretKey(String secret) {
		if (secret == null || secret.isBlank()) {
			throw new IllegalStateException("JWT 비밀키가 비어 있습니다. 환경 변수 JWT_SECRET을 설정하세요.");
		}
		byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException("JWT 비밀키는 " + MIN_SECRET_BYTES + "바이트 이상이어야 합니다.");
		}
		return new SecretKeySpec(bytes, "HmacSHA256");
	}
}
