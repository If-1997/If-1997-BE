package db.migration;

import java.sql.SQLException;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** V5 회원 번호를 유지한다. 이후 애플리케이션의 이름 규칙이 달라져도 이 이관 규칙은 고정한다. */
public class V6__Member_accounts extends BaseJavaMigration {
	@Override
	public void migrate(Context context) throws SQLException {
		var db = context.getConnection();
		try (var sql = db.createStatement()) {
			sql.execute("""
					CREATE TABLE user_oauth_accounts (
					    user_id BIGINT NOT NULL REFERENCES users(id),
					    oauth_provider VARCHAR(20) NOT NULL,
					    oauth_id VARCHAR(255) NOT NULL,
					    PRIMARY KEY (oauth_provider, oauth_id),
					    UNIQUE (user_id, oauth_provider)
					)
					""");
			sql.execute("""
					INSERT INTO user_oauth_accounts (user_id, oauth_provider, oauth_id)
					SELECT id, oauth_provider, oauth_id FROM users
					""");
			sql.execute("ALTER TABLE users ADD COLUMN nickname_key VARCHAR(64)");
			sql.execute("ALTER TABLE users ADD COLUMN nickname_changed_at TIMESTAMP WITH TIME ZONE");
			sql.execute("ALTER TABLE users ADD COLUMN merged_into BIGINT REFERENCES users(id)");
			sql.execute("CREATE INDEX idx_users_merged_into ON users(merged_into)");
			sql.execute("""
					CREATE TABLE nickname_history (
					    id BIGSERIAL PRIMARY KEY,
					    user_id BIGINT NOT NULL REFERENCES users(id),
					    old_name VARCHAR(12) NOT NULL,
					    new_name VARCHAR(12) NOT NULL,
					    changed_at TIMESTAMP WITH TIME ZONE NOT NULL
					)
					""");
			Set<String> reserved = new HashSet<>();
			try (var rows = sql.executeQuery("SELECT nickname FROM users")) {
				while (rows.next()) reserved.add(key(rows.getString(1)));
			}
			// 기존 이름을 먼저 예약한다. 대소문자나 한글 조합이 겹치면 먼저 가입한 회원이 이름을 유지한다.
			Set<String> assigned = new HashSet<>();
			try (var rows = sql.executeQuery("SELECT id, nickname FROM users ORDER BY created_at, id");
					var update = db.prepareStatement("UPDATE users SET nickname = ?, nickname_key = ? WHERE id = ?");
					var history = db.prepareStatement("""
							INSERT INTO nickname_history (user_id, old_name, new_name, changed_at)
							VALUES (?, ?, ?, CURRENT_TIMESTAMP)
							""")) {
				int number = 1;
				while (rows.next()) {
					long id = rows.getLong(1);
					String original = rows.getString(2);
					String name = original;
					if (!assigned.add(key(name))) {
						do {
							name = "회원" + number++;
						} while (!reserved.add(key(name)));
						history.setLong(1, id);
						history.setString(2, original);
						history.setString(3, name);
						history.executeUpdate();
					}
					update.setString(1, name);
					update.setString(2, key(name));
					update.setLong(3, id);
					update.executeUpdate();
				}
			}
			sql.execute("ALTER TABLE users ADD CONSTRAINT uq_member_nickname UNIQUE(nickname_key)");
			sql.execute("""
					ALTER TABLE users ADD CONSTRAINT chk_member_identity CHECK (
					    (merged_into IS NULL AND nickname_key IS NOT NULL)
					    OR (merged_into IS NOT NULL AND merged_into <> id AND nickname_key IS NULL))
					""");
			// V5의 로그인 키와 유일성 제약을 보존한다. 통합된 과거 회원만 대표 키를 비운다.
			sql.execute("ALTER TABLE users ALTER COLUMN oauth_provider DROP NOT NULL");
			sql.execute("ALTER TABLE users ALTER COLUMN oauth_id DROP NOT NULL");
			sql.execute("""
					ALTER TABLE users ADD CONSTRAINT chk_oauth_pair CHECK (
					    (oauth_provider IS NULL AND oauth_id IS NULL)
					    OR (oauth_provider IS NOT NULL AND oauth_id IS NOT NULL AND merged_into IS NULL))
					""");
		}
	}

	private static String key(String name) {
		return Normalizer.normalize(name.strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
	}
}
