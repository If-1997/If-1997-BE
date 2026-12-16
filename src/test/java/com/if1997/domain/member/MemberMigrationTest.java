package com.if1997.domain.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.if1997.domain.member.policy.NicknamePolicy;

public class MemberMigrationTest {
	private static FluentConfiguration migrations(DriverManagerDataSource db) {
		return Flyway.configure().dataSource(db)
				.placeholders(Map.of("nicknamecollation", ""));
	}

	// H2에 없는 PostgreSQL의 normalize(text)만 테스트 DB에 제공한다.
	public static String normalize(String text) {
		return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC);
	}

	@Test
	@DisplayName("V5 회원 번호와 로그인 키를 보존하고 기존 중복 이름만 이력과 함께 구분한다")
	void preservesLegacyAccounts() {
		var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
				+ ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
		migrations(db).target("5").load().migrate();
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
		migrations(db).load().migrate();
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
		assertThat(migrations(db).load().migrate().migrationsExecuted).isZero();
	}

	@Test
	@DisplayName("SQL V6의 기존 회원 키를 보정하고 새로 겹친 이름만 가입순으로 재배정한다")
	void reconcilesExistingSqlV6WithoutChangingMergedAccounts() {
		var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
				+ ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("CREATE ALIAS NORMALIZE FOR \"com.if1997.domain.member.MemberMigrationTest.normalize\"");
		migrations(db).target("6").load().migrate();
		jdbc.update("""
				INSERT INTO users (nickname, nickname_key, created_at, nickname_changed_at) VALUES
				('i별', 'i별', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP),
				('　I별　', '　ı별　', TIMESTAMP '1997-01-01 00:00:00', NULL),
				('회원1', '회원1', CURRENT_TIMESTAMP, NULL),
				('İ달', 'i달', CURRENT_TIMESTAMP, NULL),
				('i달', 'İ달', CURRENT_TIMESTAMP, NULL)
				""");
		jdbc.update("INSERT INTO users (nickname, created_at, merged_into) VALUES ('i별', CURRENT_TIMESTAMP, 2)");
		jdbc.update("INSERT INTO nickname_history (user_id, old_name, new_name, changed_at) VALUES (1, '이전', 'i별', CURRENT_TIMESTAMP)");

		var flyway = migrations(db).load();
		flyway.migrate();
		assertThat(jdbc.queryForList("SELECT nickname_key FROM users ORDER BY id", String.class))
				.containsExactly("회원2", "i별", "회원1", "i\u0307달", "i달", null);
		assertThat(jdbc.queryForList("SELECT nickname FROM users ORDER BY id", String.class))
				.containsExactly("회원2", "　I별　", "회원1", "İ달", "i달", "i별");
		assertThat(jdbc.queryForList("SELECT new_name FROM nickname_history WHERE user_id = 1 ORDER BY id", String.class))
				.containsExactly("i별", "회원2");
		assertThat(jdbc.queryForObject("SELECT nickname_changed_at IS NULL FROM users WHERE id = 1", Boolean.class)).isTrue();
		jdbc.query("SELECT nickname, nickname_key FROM users WHERE merged_into IS NULL", row -> {
			String name = NicknamePolicy.normalizeNickname(row.getString("nickname"));
			assertThat(row.getString("nickname_key")).isEqualTo(NicknamePolicy.nameKey(name));
		});
		assertThat(flyway.migrate().migrationsExecuted).isZero();
	}
}
