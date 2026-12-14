package com.if1997.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.Outcome;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.RecoverySpeed;
import com.if1997.contract.model.Reveal;
import com.if1997.contract.model.Scenario;
import com.if1997.contract.model.Side;
import com.if1997.contract.model.Trade;

/** 실제 H2(test 프로파일) + Flyway로 적용된 스키마에 insert되는지, 실패하면 아무것도 안 남는지(F10a-1) 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
class JpaGameRecordWriterTest {

	private static final Scenario SCENARIO =
			new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.INTERNET);
	private static final Instant STARTED_AT = Instant.parse("2026-01-01T00:00:00Z");
	private static final Instant FINISHED_AT = Instant.parse("2026-01-01T01:00:00Z");

	@Autowired
	private JpaGameRecordWriter writer;
	@Autowired
	private GameRepository gameRepository;
	@Autowired
	private GamePlayerRepository gamePlayerRepository;
	@Autowired
	private TradeRepository tradeRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private PlayerResult memberPlayer(int seat, int rank) {
		Principal principal = new Principal(PrincipalType.USER, "42", "회원" + seat);
		return new PlayerResult(seat, principal, "회원" + seat, 1_000_000L, 2_000_000L, rank, Outcome.SURVIVED, true);
	}

	private PlayerResult guestPlayer(int seat, int rank) {
		String guestId = UUID.randomUUID().toString();
		Principal principal = new Principal(PrincipalType.GUEST, guestId, "손님" + seat);
		return new PlayerResult(seat, principal, "손님" + seat, 500_000L, 300_000L, rank, Outcome.BARELY, false);
	}

	/** game_players.user_id는 users(id)를 참조하는 FK라, 테스트에서도 실제로 존재하는 회원 행이 있어야 한다. */
	private void givenMember(long userId) {
		jdbcTemplate.update(
				"INSERT INTO users (id, oauth_provider, oauth_id, nickname, created_at) VALUES (?, ?, ?, ?, ?)",
				userId, "KAKAO", "oauth-" + userId, "회원" + userId, Instant.now());
	}

	@Test
	void 정상_종료는_games_game_players_trades를_한_트랜잭션으로_남긴다() {
		givenMember(42L);
		String gameId = UUID.randomUUID().toString();
		PlayerResult member = memberPlayer(0, 1);
		PlayerResult guest = guestPlayer(1, 2);
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(member, guest));
		Trade trade = new Trade(0, 3, null, "NEULBOM", Side.BUY, 10, 10_000L, 100L, false);

		writer.saveFinished(result, 777L, List.of(trade), STARTED_AT, FINISHED_AT);

		UUID id = UUID.fromString(gameId);
		GameEntity game = gameRepository.findById(id).orElseThrow();
		assertThat(game.mode()).isEqualTo(GameMode.MULTI);
		assertThat(game.seed()).isEqualTo(777L);
		assertThat(game.crisis()).isEqualTo(CrisisSeverity.STRONG);
		assertThat(game.recovery()).isEqualTo(RecoverySpeed.SLOW);
		assertThat(game.boomSector()).isEqualTo(BoomSector.INTERNET);
		assertThat(game.status()).isEqualTo(GameStatus.FINISHED);
		assertThat(game.startedAt()).isEqualTo(STARTED_AT);
		assertThat(game.finishedAt()).isEqualTo(FINISHED_AT);

		List<GamePlayerEntity> players = gamePlayerRepository.findByGameId(id);
		assertThat(players).hasSize(2);
		GamePlayerEntity memberRow = players.stream().filter(p -> p.seat() == 0).findFirst().orElseThrow();
		assertThat(memberRow.userId()).isEqualTo(42L);
		assertThat(memberRow.guestId()).isNull();
		assertThat(memberRow.finalCash()).isEqualTo(1_000_000L);
		assertThat(memberRow.finalAsset()).isEqualTo(2_000_000L);
		assertThat(memberRow.rank()).isEqualTo(1);
		assertThat(memberRow.outcome()).isEqualTo(Outcome.SURVIVED);
		assertThat(memberRow.finishedConnected()).isTrue();
		GamePlayerEntity guestRow = players.stream().filter(p -> p.seat() == 1).findFirst().orElseThrow();
		assertThat(guestRow.userId()).isNull();
		assertThat(guestRow.guestId()).isEqualTo(UUID.fromString(guest.principal().id()));

		List<TradeEntity> trades = tradeRepository.findByGameId(id);
		assertThat(trades).singleElement().satisfies(t -> {
			assertThat(t.seat()).isEqualTo(0);
			assertThat(t.turn()).isEqualTo(3);
			assertThat(t.week()).isNull();
			assertThat(t.companyCode()).isEqualTo("NEULBOM");
			assertThat(t.side()).isEqualTo(Side.BUY);
			assertThat(t.quantity()).isEqualTo(10);
			assertThat(t.price()).isEqualTo(10_000L);
			assertThat(t.fee()).isEqualTo(100L);
			assertThat(t.createdAt()).isEqualTo(FINISHED_AT);
		});
	}

	@Test
	void 중단_MULTI는_games만_ABORTED로_남기고_seed와_시나리오는_null이다() {
		String gameId = UUID.randomUUID().toString();

		writer.saveAbortedMulti(gameId, GameMode.MULTI, STARTED_AT, FINISHED_AT);

		GameEntity game = gameRepository.findById(UUID.fromString(gameId)).orElseThrow();
		assertThat(game.mode()).isEqualTo(GameMode.MULTI);
		assertThat(game.status()).isEqualTo(GameStatus.ABORTED);
		assertThat(game.seed()).isNull();
		assertThat(game.crisis()).isNull();
		assertThat(game.recovery()).isNull();
		assertThat(game.boomSector()).isNull();
		assertThat(gamePlayerRepository.findByGameId(UUID.fromString(gameId))).isEmpty();
		assertThat(tradeRepository.findByGameId(UUID.fromString(gameId))).isEmpty();
	}

	@Test
	void 저장_도중_실패하면_games_행도_남지_않는다() {
		String gameId = UUID.randomUUID().toString();
		// 같은 자리 번호 두 명 — game_players의 unique(game_id, seat) 제약을 어긴다.
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(guestPlayer(0, 1), guestPlayer(0, 2)));

		assertThatThrownBy(() -> writer.saveFinished(result, 1L, List.of(), STARTED_AT, FINISHED_AT))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThat(gameRepository.findById(UUID.fromString(gameId))).isEmpty();
	}
}
