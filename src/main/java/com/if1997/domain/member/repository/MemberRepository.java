package com.if1997.domain.member.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import com.if1997.contract.auth.LoginProvider;

@Repository
public class MemberRepository {
	private final JdbcTemplate jdbc;

	public MemberRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public record Profile(String nickname, Instant changedAt) {}

	public Optional<Profile> profile(long id) {
		return jdbc.query("SELECT nickname, nickname_changed_at FROM users WHERE id = ? AND merged_into IS NULL",
				(rs, row) -> {
					var last = rs.getObject(2, OffsetDateTime.class);
					return new Profile(rs.getString(1), last == null ? null : last.toInstant());
				}, id).stream().findFirst();
	}

	public boolean available(String key) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE nickname_key = ?", Long.class, key) == 0;
	}

	public long insert(String name, String nicknameKey, Instant now, LoginProvider provider, String key) {
		var holder = new GeneratedKeyHolder();
		jdbc.update(db -> {
			var statement = db.prepareStatement("""
					INSERT INTO users (nickname, nickname_key, created_at, oauth_provider, oauth_id)
					VALUES (?, ?, ?, ?, ?)
					""", new String[]{"id"});
			statement.setString(1, name);
			statement.setString(2, nicknameKey);
			statement.setTimestamp(3, Timestamp.from(now));
			statement.setString(4, provider.name());
			statement.setString(5, key);
			return statement;
		}, holder);
		return holder.getKey().longValue();
	}

	public boolean lock(long id) {
		return !jdbc.query("SELECT id FROM users WHERE id = ? AND merged_into IS NULL FOR UPDATE",
				(rs, row) -> rs.getLong(1), id).isEmpty();
	}

	public void rename(long user, String name, String key, Instant now) {
		jdbc.update("UPDATE users SET nickname = ?, nickname_key = ?, nickname_changed_at = ? WHERE id = ?",
				name, key, Timestamp.from(now), user);
	}

	public boolean overlap(long user, long other) {
		return jdbc.queryForObject("""
				SELECT EXISTS (
				    SELECT 1 FROM game_players a JOIN game_players b ON b.game_id = a.game_id
				    JOIN users ua ON ua.id = a.user_id JOIN users ub ON ub.id = b.user_id
				    WHERE COALESCE(ua.merged_into, ua.id) = ? AND COALESCE(ub.merged_into, ub.id) = ?
				)
				""", Boolean.class, user, other);
	}

	public void merge(long user, long other) {
		jdbc.update("""
				UPDATE users SET merged_into = ?, nickname_key = NULL, oauth_provider = NULL, oauth_id = NULL
				WHERE id = ? OR merged_into = ?
				""", user, other, other);
	}

	public void replaceLogin(long user, LoginProvider provider, String key) {
		jdbc.update("UPDATE users SET oauth_provider = ?, oauth_id = ? WHERE id = ?", provider.name(), key, user);
	}
}
