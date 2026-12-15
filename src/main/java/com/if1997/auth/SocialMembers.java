package com.if1997.auth;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

@Repository
class SocialMembers {
	private final JdbcTemplate jdbc;
	private final Clock clock;

	SocialMembers(JdbcTemplate jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	Principal findOrCreate(LoginProvider provider, String key, String nickname) {
		return find(provider, key).orElseGet(() -> {
			String name = AuthController.validNickname(nickname);
			try {
				jdbc.update("""
						INSERT INTO users (oauth_provider, oauth_id, nickname, created_at)
						VALUES (?, ?, ?, ?)
						""", provider.name(), key, name, Timestamp.from(clock.instant()));
			} catch (DuplicateKeyException duplicate) {
				// 동시에 첫 로그인한 두 요청 중 먼저 저장된 회원을 사용한다.
				return find(provider, key).orElseThrow(() -> duplicate);
			}
			return find(provider, key).orElseThrow();
		});
	}

	Optional<Principal> find(LoginProvider provider, String key) {
		return jdbc.query("SELECT id, nickname FROM users WHERE oauth_provider = ? AND oauth_id = ?",
				(rs, row) -> new Principal(PrincipalType.USER, Long.toString(rs.getLong("id")),
						rs.getString("nickname")), provider.name(), key).stream().findFirst();
	}
}
