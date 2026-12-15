package com.if1997.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class MemberMigrationTest {
	@Test
	@DisplayName("V5 회원 번호와 로그인 키를 보존하고 기존 중복 이름만 이력과 함께 구분한다")
	void preservesLegacyAccounts() {
		var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
				+ ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
		Flyway.configure().dataSource(db).target("5").load().migrate();
		var jdbc = new JdbcTemplate(db);
		jdbc.update("""
				INSERT INTO users (oauth_provider, oauth_id, nickname, created_at) VALUES
				('NAVER', 'first', 'Alpha', CURRENT_TIMESTAMP),
				('GOOGLE', 'second', 'alpha', CURRENT_TIMESTAMP),
				('NAVER', 'third', '회원1', CURRENT_TIMESTAMP)
				""");
		Flyway.configure().dataSource(db).load().migrate();
		assertThat(jdbc.queryForList("SELECT oauth_provider || '/' || oauth_id FROM users ORDER BY id", String.class))
				.containsExactly("NAVER/first", "GOOGLE/second", "NAVER/third");
		assertThat(jdbc.queryForList("SELECT nickname FROM users ORDER BY id", String.class))
				.containsExactly("Alpha", "회원2", "회원1");
		assertThat(jdbc.queryForList("SELECT oauth_id FROM user_oauth_accounts ORDER BY user_id", String.class))
				.containsExactly("first", "second", "third");
		assertThat(jdbc.queryForObject("SELECT old_name FROM nickname_history WHERE user_id = 2", String.class))
				.isEqualTo("alpha");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE nickname_changed_at IS NULL", Long.class))
				.isEqualTo(3L);
	}
}
