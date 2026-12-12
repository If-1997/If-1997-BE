package com.if1997.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

/**
 * Principal을 JWT로 만들고 읽는다. 회원과 손님은 같은 모양의 토큰을 쓴다 (PRD "인증, 손님, 권한").
 * subject는 id, type과 nickname은 따로 담는다. 읽을 수 없는 토큰은 예외 대신 빈 값을 돌려준다.
 */
@Component
public class JwtService {

	static final String CLAIM_TYPE = "type";
	static final String CLAIM_NICKNAME = "nickname";

	private final JwtEncoder encoder;
	private final JwtDecoder decoder;
	private final Clock clock;
	private final Duration ttl;

	public JwtService(JwtEncoder encoder, JwtDecoder decoder, AuthProperties properties, Clock clock) {
		this.encoder = encoder;
		this.decoder = decoder;
		this.clock = clock;
		this.ttl = properties.tokenTtl();
	}

	public String issue(Principal principal) {
		Instant now = clock.instant();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.subject(principal.id())
				.issuedAt(now)
				.expiresAt(now.plus(ttl))
				.claim(CLAIM_TYPE, principal.type().name())
				.claim(CLAIM_NICKNAME, principal.nickname())
				.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	/** 서명이 맞고 만료되지 않았고 필요한 값이 모두 있을 때만 Principal을 돌려준다. */
	public Optional<Principal> parse(String token) {
		try {
			Jwt jwt = decoder.decode(token);
			String type = jwt.getClaimAsString(CLAIM_TYPE);
			String nickname = jwt.getClaimAsString(CLAIM_NICKNAME);
			String id = jwt.getSubject();
			if (type == null || nickname == null || id == null) {
				return Optional.empty();
			}
			return Optional.of(new Principal(PrincipalType.valueOf(type), id, nickname));
		} catch (JwtException | IllegalArgumentException e) {
			return Optional.empty();
		}
	}
}
