package com.if1997.domain.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

public class MemberMigrationTest {
	// H2에 없는 PostgreSQL의 normalize(text)만 테스트 DB에 제공한다.
	public static String normalize(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
	}

	@Test
	@DisplayName("V5 회원 번호와 로그인 키를 보존하고 기존 중복 이름만 이력과 함께 구분한다")
	void preservesLegacyAccounts() {
		var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
				+ ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
		Flyway.configure().dataSource(db).target("5").load().migrate();
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("CREATE ALIAS NORMALIZE FOR \"com.if1997.domain.member.MemberMigrationTest.normalize\"");
		jdbc.update("""
				INSERT INTO users (oauth_provider, oauth_id, nickname, created_at) VALUES
				('NAVER', 'first', 'Alpha', CURRENT_TIMESTAMP),
				('GOOGLE', 'second', 'alpha', CURRENT_TIMESTAMP),
				('NAVER', 'third', '회원1', CURRENT_TIMESTAMP),
				('GOOGLE', 'fourth', '가나다', CURRENT_TIMESTAMP),
				('NAVER', 'fifth', '가나다', TIMESTAMP '1997-01-01 00:00:00'),
				('GOOGLE', 'sixth', '회원3', CURRENT_TIMESTAMP)
				""");
		Flyway.configure().dataSource(db).load().migrate();
		assertThat(jdbc.queryForList("SELECT oauth_provider || '/' || oauth_id FROM users ORDER BY id", String.class))
				.containsExactly("NAVER/first", "GOOGLE/second", "NAVER/third", "GOOGLE/fourth", "NAVER/fifth", "GOOGLE/sixth");
		assertThat(jdbc.queryForList("SELECT nickname FROM users ORDER BY id", String.class))
				.containsExactly("Alpha", "회원2", "회원1", "회원4", "가나다", "회원3");
		assertThat(jdbc.queryForList("SELECT oauth_id FROM user_oauth_accounts ORDER BY user_id", String.class))
				.containsExactly("first", "second", "third", "fourth", "fifth", "sixth");
		assertThat(jdbc.queryForObject("SELECT old_name FROM nickname_history WHERE user_id = 2", String.class))
				.isEqualTo("alpha");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE nickname_changed_at IS NULL", Long.class))
				.isEqualTo(6L);
		assertThat(jdbc.queryForObject("SELECT nickname_key FROM users WHERE id = 5", String.class))
				.isEqualTo("가나다");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM nickname_history", Long.class)).isEqualTo(2L);
		assertThat(Flyway.configure().dataSource(db).load().migrate().migrationsExecuted).isZero();
	}
}
