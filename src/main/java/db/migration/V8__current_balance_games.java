package db.migration;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** DB별 최초 패치 시각을 뷰에 고정한다. 기존 판과 계정은 그대로 두고 재시작 시에도 같은 기준을 쓴다. */
public class V8__current_balance_games extends BaseJavaMigration {

	@Override
	public void migrate(Context context) throws SQLException {
		// 게임의 started_at과 같은 서버 시계를 사용한다. 뷰에서 CURRENT_TIMESTAMP를 쓰면 조회마다 기준이 바뀐다.
		String cutoff = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSxxx")
				.withZone(ZoneOffset.UTC).format(Instant.now());
		try (var statement = context.getConnection().createStatement()) {
			statement.execute("""
					CREATE VIEW current_balance_games AS
					SELECT id, finished_at FROM games
					WHERE status = 'FINISHED' AND started_at >= TIMESTAMP WITH TIME ZONE '%s'
					""".formatted(cutoff));
		}
	}
}
