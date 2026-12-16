package com.if1997.domain.member.repository;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class NicknameHistoryRepository {
	private final JdbcTemplate jdbc;

	public NicknameHistoryRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void append(long user, String oldName, String newName, Instant now) {
		jdbc.update("""
				INSERT INTO nickname_history (user_id, old_name, new_name, changed_at) VALUES (?, ?, ?, ?)
				""", user, oldName, newName, Timestamp.from(now));
	}
}
