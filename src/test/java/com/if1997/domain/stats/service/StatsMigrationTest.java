package com.if1997.domain.stats.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.if1997.contract.model.GameMode;

class StatsMigrationTest {

	@Test
	void 이전_기록을_보존하고_재시작해도_첫_패치의_집계_기준을_유지한다() {
		var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
				+ ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
		var jdbc = new JdbcTemplate(db);
		jdbc.execute("CREATE ALIAS NORMALIZE FOR \"com.if1997.domain.member.MemberMigrationTest.normalize\"");
		var config = Flyway.configure().dataSource(db).placeholders(Map.of("nicknamecollation", ""));
		config.target("7").load().migrate();
		var saved = new SavedGames(jdbc);
		UUID old = saved.finishedBy(1, "회원1", GameMode.SINGLE, 80_000_000L, 1, Instant.EPOCH);

		config.target("8").load().migrate();
		assertThat(jdbc.queryForList("SELECT id FROM current_balance_games", UUID.class)).isEmpty();
		Instant start = Instant.now();
		UUID current = saved.game(GameMode.SINGLE, "FINISHED", start, start.plusSeconds(60));
		saved.member(current, 0, 1, "회원1", GameMode.SINGLE, 50_000_000L, 1);

		assertThat(config.load().migrate().migrationsExecuted).isZero();
		assertThat(jdbc.queryForList("SELECT id FROM current_balance_games", UUID.class)).containsExactly(current);
		assertThat(jdbc.queryForList("SELECT game_id FROM game_players", UUID.class))
				.containsExactlyInAnyOrder(old, current);
	}
}
