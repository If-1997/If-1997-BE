package com.if1997.domain.member.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.if1997.contract.auth.LoginProvider;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

@Repository
public class OAuthAccountRepository {
	private final JdbcTemplate jdbc;

	public OAuthAccountRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Principal> find(LoginProvider provider, String key) {
		return jdbc.query("""
				SELECT u.id, u.nickname FROM user_oauth_accounts a JOIN users u ON u.id = a.user_id
				WHERE a.oauth_provider = ? AND a.oauth_id = ? AND u.merged_into IS NULL
				""", (rs, row) -> new Principal(PrincipalType.USER, Long.toString(rs.getLong("id")),
						rs.getString("nickname")), provider.name(), key).stream().findFirst();
	}

	public void attach(long user, LoginProvider provider, String key) {
		jdbc.update("INSERT INTO user_oauth_accounts (user_id, oauth_provider, oauth_id) VALUES (?, ?, ?)",
				user, provider.name(), key);
	}

	public List<LoginProvider> providers(long user) {
		return jdbc.query("""
				SELECT oauth_provider FROM user_oauth_accounts WHERE user_id = ? ORDER BY oauth_provider
				""", (rs, row) -> LoginProvider.valueOf(rs.getString(1)), user);
	}

	public int detach(long user, LoginProvider provider, String key) {
		return jdbc.update("DELETE FROM user_oauth_accounts WHERE user_id = ? AND oauth_provider = ? AND oauth_id = ?",
				user, provider.name(), key);
	}

	public void transfer(long user, long other) {
		jdbc.update("UPDATE user_oauth_accounts SET user_id = ? WHERE user_id = ?", user, other);
	}
}
