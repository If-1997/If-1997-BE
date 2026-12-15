package com.if1997.auth;

import java.sql.Timestamp;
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

	private static String nameKey(String normalizedNickname) {
		return normalizedNickname.toLowerCase(Locale.ROOT);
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

	record RenameResult(Account account, boolean changed) {}

	RenameResult rename(long user, String nickname) {
		String name = AuthController.normalizeNickname(nickname);
		try {
			return transaction.execute(status -> {
				lock(user);
				Account current = account(user);
				// 이전 규칙으로 허용된 분해형 한 글자도 그대로 유지할 때는 변경으로 처리하지 않는다.
				if (AuthController.normalizeNickname(current.nickname()).equals(name)) {
					return new RenameResult(current, false);
				}
				AuthController.validateNormalizedNickname(name);
				Instant now = clock.instant();
				if (current.nicknameChangeAllowedAt() != null && now.isBefore(current.nicknameChangeAllowedAt())) {
					throw new ApiException(ErrorCode.NICKNAME_COOLDOWN);
				}
				jdbc.update("UPDATE users SET nickname = ?, nickname_key = ?, nickname_changed_at = ? WHERE id = ?",
						name, nameKey(name), Timestamp.from(now), user);
				jdbc.update("""
						INSERT INTO nickname_history (user_id, old_name, new_name, changed_at) VALUES (?, ?, ?, ?)
						""", user, current.nickname(), name, Timestamp.from(now));
				return new RenameResult(account(user), true);
			});
		} catch (DuplicateKeyException duplicate) {
			throw new ApiException(ErrorCode.NICKNAME_TAKEN);
		}
	}

	/** 확인 화면 이후에 소유권이 바뀌면 작업 종류를 자동 전환하지 않는다. */
	void apply(long user, AccountChange change) {
		try {
			transaction.executeWithoutResult(status -> {
				long other = change.sourceId() == null ? user : change.sourceId();
				lock(Math.min(user, other));
				if (other != user) lock(Math.max(user, other));
				var proof = find(change.proofProvider(), change.proofKey());
				if (proof.isEmpty() || !proof.get().id().equals(Long.toString(user))) {
					throw new ApiException(ErrorCode.ACCOUNT_VERIFICATION_FAILED);
				}
				var owner = find(change.target(), change.targetKey());
				if (!owner.equals(Optional.ofNullable(change.source()))) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
				switch (change.operation()) {
					case LINK -> attach(user, change.target(), change.targetKey());
					case UNLINK -> {
						if (account(user).providers().size() < 2) throw new ApiException(ErrorCode.LAST_PROVIDER);
						int removed = jdbc.update("""
								DELETE FROM user_oauth_accounts WHERE user_id = ? AND oauth_provider = ? AND oauth_id = ?
								""", user, change.target().name(), change.targetKey());
						if (removed != 1) throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
						jdbc.update("UPDATE users SET oauth_provider = ?, oauth_id = ? WHERE id = ?",
								change.proofProvider().name(), change.proofKey(), user);
					}
					case MERGE -> merge(user, other);
				}
			});
		} catch (DuplicateKeyException duplicate) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
	}

	/** 기록 원본을 수정하지 않고 통계 조회용 대표 회원만 옮긴다. 매번 한 단계로 유지한다. */
	private void merge(long user, long other) {
		if (user == other || account(user).providers().size() != 1 || account(other).providers().size() != 1) {
			throw new ApiException(ErrorCode.ACCOUNT_CONFLICT);
		}
		boolean overlap = jdbc.queryForObject("""
				SELECT EXISTS (
				    SELECT 1 FROM game_players a JOIN game_players b ON b.game_id = a.game_id
				    JOIN users ua ON ua.id = a.user_id JOIN users ub ON ub.id = b.user_id
				    WHERE COALESCE(ua.merged_into, ua.id) = ? AND COALESCE(ub.merged_into, ub.id) = ?
				)
				""", Boolean.class, user, other);
		if (overlap) throw new ApiException(ErrorCode.ACCOUNT_OVERLAP);
		jdbc.update("UPDATE user_oauth_accounts SET user_id = ? WHERE user_id = ?", user, other);
		jdbc.update("""
				UPDATE users SET merged_into = ?, nickname_key = NULL, oauth_provider = NULL, oauth_id = NULL
				WHERE id = ? OR merged_into = ?
				""", user, other, other);
	}
}
