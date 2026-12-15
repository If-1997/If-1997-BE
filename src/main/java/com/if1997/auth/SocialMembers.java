package com.if1997.auth;

import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;

@Repository
class SocialMembers {
	private static final Duration COOLDOWN = Duration.ofDays(7);
	private final JdbcTemplate jdbc;
	private final Clock clock;
	private final TransactionTemplate transaction;

	SocialMembers(JdbcTemplate jdbc, Clock clock, PlatformTransactionManager manager) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.transaction = new TransactionTemplate(manager);
	}

	record Account(String nickname, Instant nicknameChangeAllowedAt, List<LoginProvider> providers) {}

	private static String nameKey(String nickname) {
		return Normalizer.normalize(nickname, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
	}

	boolean available(String nickname) {
		String key = nameKey(AuthController.validNickname(nickname));
		return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE nickname_key = ?", Long.class, key) == 0;
	}

	Optional<Principal> find(LoginProvider provider, String key) {
		return jdbc.query("""
				SELECT u.id, u.nickname FROM user_oauth_accounts a JOIN users u ON u.id = a.user_id
				WHERE a.oauth_provider = ? AND a.oauth_id = ? AND u.merged_into IS NULL
				""", (rs, row) -> new Principal(PrincipalType.USER, Long.toString(rs.getLong("id")),
						rs.getString("nickname")), provider.name(), key).stream().findFirst();
	}

	Principal findOrCreate(LoginProvider provider, String key, String nickname) {
		var existing = find(provider, key);
		if (existing.isPresent()) return existing.get();
		String name = AuthController.validNickname(nickname);
		try {
			return transaction.execute(status -> {
				var holder = new GeneratedKeyHolder();
				jdbc.update(db -> {
					var statement = db.prepareStatement("""
							INSERT INTO users (nickname, nickname_key, created_at, oauth_provider, oauth_id)
							VALUES (?, ?, ?, ?, ?)
							""", new String[]{"id"});
					statement.setString(1, name);
					statement.setString(2, nameKey(name));
					statement.setTimestamp(3, Timestamp.from(clock.instant()));
					statement.setString(4, provider.name());
					statement.setString(5, key);
					return statement;
				}, holder);
				long id = holder.getKey().longValue();
				attach(id, provider, key);
				return new Principal(PrincipalType.USER, Long.toString(id), name);
			});
		} catch (DuplicateKeyException duplicate) {
			// PostgreSQL에서는 충돌한 트랜잭션을 롤백한 뒤에만 다시 읽을 수 있다.
			return find(provider, key).orElseThrow(() -> new ApiException(ErrorCode.NICKNAME_TAKEN));
		}
	}

	private void attach(long user, LoginProvider provider, String key) {
		jdbc.update("INSERT INTO user_oauth_accounts (user_id, oauth_provider, oauth_id) VALUES (?, ?, ?)",
				user, provider.name(), key);
	}

	Account account(long user) {
		var providers = jdbc.query("""
				SELECT oauth_provider FROM user_oauth_accounts WHERE user_id = ? ORDER BY oauth_provider
				""", (rs, row) -> LoginProvider.valueOf(rs.getString(1)), user);
		return jdbc.query("SELECT nickname, nickname_changed_at FROM users WHERE id = ? AND merged_into IS NULL",
				(rs, row) -> {
					var last = rs.getObject(2, OffsetDateTime.class);
					return new Account(rs.getString(1), last == null ? null : last.toInstant().plus(COOLDOWN), providers);
				}, user).stream().findFirst().orElseThrow(() -> new ApiException(ErrorCode.ACCOUNT_CONFLICT));
	}

	private void lock(long id) {
		if (jdbc.query("SELECT id FROM users WHERE id = ? AND merged_into IS NULL FOR UPDATE",
				(rs, row) -> rs.getLong(1), id).isEmpty()) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
	}

	Account rename(long user, String nickname) {
		String name = AuthController.validNickname(nickname);
		try {
			return transaction.execute(status -> {
				lock(user);
				Account current = account(user);
				if (current.nickname().equals(name)) return current;
				Instant now = clock.instant();
				if (current.nicknameChangeAllowedAt() != null && now.isBefore(current.nicknameChangeAllowedAt())) {
					throw new ApiException(ErrorCode.NICKNAME_COOLDOWN);
				}
				jdbc.update("UPDATE users SET nickname = ?, nickname_key = ?, nickname_changed_at = ? WHERE id = ?",
						name, nameKey(name), Timestamp.from(now), user);
				jdbc.update("""
						INSERT INTO nickname_history (user_id, old_name, new_name, changed_at) VALUES (?, ?, ?, ?)
						""", user, current.nickname(), name, Timestamp.from(now));
				return account(user);
			});
		} catch (DuplicateKeyException duplicate) {
			throw new ApiException(ErrorCode.NICKNAME_TAKEN);
		}
	}
}
