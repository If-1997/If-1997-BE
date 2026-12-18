package com.if1997.domain.result.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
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
import com.if1997.domain.result.entity.GameEntity;
import com.if1997.domain.result.entity.GamePlayerEntity;
import com.if1997.domain.result.entity.GameStatus;
import com.if1997.domain.result.entity.TradeEntity;

/** 실제 H2(test 프로파일) + Flyway로 적용된 스키마에 insert되는지, 실패하면 아무것도 안 남는지(F10a-1) 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
class JpaGameRecordWriterTest {

	private static final Scenario SCENARIO =
			new Scenario(CrisisSeverity.STRONG, RecoverySpeed.SLOW, BoomSector.INTERNET);
	private static final Instant STARTED_AT = Instant.parse("2026-01-01T00:00:00Z");
	private static final Instant TRADED_AT = Instant.parse("2026-01-01T00:30:00Z");
	private static final Instant FINISHED_AT = Instant.parse("2026-01-01T01:00:00Z");
	/** users.id는 BIGSERIAL이라, 다른 테스트가 같은 공유 DB에 만든 회원 수만큼 자동증가 값이 올라간다.
	 * 작은 고정 값(예: 42)을 쓰면 다른 테스트가 만든 회원 수에 따라 우연히 같은 id가 나와 PK 충돌이
	 * 날 수 있다(리뷰에서 지적됨, CI에서 실제로 1회 재현됨). 시퀀스가 절대 안 닿을 만큼 큰 값을 쓴다. */
	private static final long MEMBER_ID = 9_000_000_000L;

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
		Principal principal = new Principal(PrincipalType.USER, String.valueOf(MEMBER_ID), "회원" + seat);
		return new PlayerResult(seat, principal, "회원" + seat, 1_000_000L, 2_000_000L, rank, Outcome.SURVIVED, true);
	}

	private PlayerResult guestPlayer(int seat, int rank) {
		String guestId = UUID.randomUUID().toString();
		Principal principal = new Principal(PrincipalType.GUEST, guestId, "손님" + seat);
		return new PlayerResult(seat, principal, "손님" + seat, 500_000L, 300_000L, rank, Outcome.BARELY, false);
	}

	/** user_id는 users(id)를 FK로 걸지 않는다(의도적, 아래 테스트 참고) — 그래도 실존하는 회원을 흉내 내려고 넣어 둔다. */
	private void givenMember(long userId) {
		jdbcTemplate.update(
				"INSERT INTO users (id, nickname, nickname_key, created_at) VALUES (?, ?, ?, ?)",
				userId, "회원" + userId, "회원" + userId, Instant.now().atOffset(ZoneOffset.UTC));
	}

	@Test
	@DisplayName("정상 종료 시 games, game_players, trades를 한 트랜잭션으로 저장한다")
	void savesFinishedGamePlayersAndTradesAtomically() {
		givenMember(MEMBER_ID);
		String gameId = UUID.randomUUID().toString();
		PlayerResult member = memberPlayer(0, 1);
		PlayerResult guest = guestPlayer(1, 2);
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(member, guest));
		Trade trade = new Trade(0, 3, null, "NEULBOM", Side.BUY, 10, 10_000L, 100L, false, TRADED_AT);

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
		assertThat(memberRow.userId()).isEqualTo(MEMBER_ID);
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
			assertThat(t.createdAt()).isEqualTo(TRADED_AT);
		});
	}

	/**
	 * user_id에 REFERENCES users(id)를 걸면, 소셜 로그인이 실제로 붙어 회원이 한 명이라도 섞인 판에서 그
	 * 회원의 users 행이 아직 없을 때 FK 위반으로 트랜잭션 전체가 롤백된다 — 같은 판의 손님들 기록까지
	 * 통째로, 아무 알림도 없이 사라진다(onGameEnd의 리스너 예외는 로그만 남기고 삼켜진다). 그래서 user_id는
	 * FK를 걸지 않는다 — 이 테스트는 users 행이 없는 회원이 섞여도 그 판 전체가 정상적으로 저장되는지 확인한다.
	 */
	@Test
	@DisplayName("회원의 users 행이 없어도 그 판 전체가 저장된다")
	void savesGameWithoutUserRow() {
		String gameId = UUID.randomUUID().toString();
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(memberPlayer(0, 1), guestPlayer(1, 2)));

		writer.saveFinished(result, 1L, List.of(), STARTED_AT, FINISHED_AT);

		List<GamePlayerEntity> players = gamePlayerRepository.findByGameId(UUID.fromString(gameId));
		assertThat(players).hasSize(2);
		assertThat(gameRepository.findById(UUID.fromString(gameId))).isPresent();
	}

	/** user_id/guest_id 둘 다 비었거나 둘 다 채워진 행은 chk_game_players_user_xor_guest가 막는다. */
	@Test
	@DisplayName("user_id와 guest_id 중 정확히 하나만 있어야 저장된다")
	void requiresExactlyOnePlayerIdentity() {
		UUID gameId = UUID.randomUUID();
		gameRepository.save(new GameEntity(gameId, GameMode.MULTI, 1L, CrisisSeverity.WEAK, RecoverySpeed.FAST,
				BoomSector.EXPORT, GameStatus.FINISHED, STARTED_AT, FINISHED_AT));

		assertThatThrownBy(() -> gamePlayerRepository.saveAndFlush(new GamePlayerEntity(gameId, 0, null, null,
				"손님0", GameMode.MULTI, 0L, 0L, 1, Outcome.BANKRUPT, true)))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> gamePlayerRepository.saveAndFlush(new GamePlayerEntity(gameId, 1, 1L,
				UUID.randomUUID(), "손님1", GameMode.MULTI, 0L, 0L, 1, Outcome.BANKRUPT, true)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	@DisplayName("중단된 함께 하기는 games에만 ABORTED로 남기고 시드와 시나리오는 null이다")
	void savesOnlyAbortedGameWithoutScenario() {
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

	/**
	 * Room.uniqueNickname()은 방 안에서 닉네임이 겹치면 "#2"~"#4"(방 정원 4명)를 붙인다 — 원래 닉네임이
	 * 12자여도 표시용 이름은 최대 14자가 된다(PRD "닉네임은 2~12자... 12자 제한은 원래 닉네임에만 적용").
	 * nickname 컬럼이 12자였을 때는 이런 판이 제약 위반으로 통째로 롤백됐다(리뷰에서 지적됨).
	 */
	@Test
	@DisplayName("방에서 중복을 피하려고 14자가 된 닉네임도 저장한다")
	void savesNicknameWithSeatSuffix() {
		String gameId = UUID.randomUUID().toString();
		String fourteenChars = "aaaaaaaaaaaa#2";
		assertThat(fourteenChars).hasSize(14);
		PlayerResult player = new PlayerResult(0, new Principal(PrincipalType.GUEST, UUID.randomUUID().toString(),
				fourteenChars), fourteenChars, 1_000_000L, 1_000_000L, 1, Outcome.SURVIVED, true);
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(player));

		writer.saveFinished(result, 1L, List.of(), STARTED_AT, FINISHED_AT);

		GamePlayerEntity saved = gamePlayerRepository.findByGameId(UUID.fromString(gameId)).getFirst();
		assertThat(saved.nickname()).isEqualTo(fourteenChars);
	}

	@Test
	@DisplayName("alreadySaved는 games 행이 있으면 true, 없으면 false를 반환한다")
	void checksWhetherGameExists() {
		String gameId = UUID.randomUUID().toString();
		writer.saveAbortedMulti(gameId, GameMode.MULTI, STARTED_AT, FINISHED_AT);

		assertThat(writer.alreadySaved(gameId)).isTrue();
		assertThat(writer.alreadySaved(UUID.randomUUID().toString())).isFalse();
	}

	@Test
	@DisplayName("저장 중 실패하면 games 행도 남지 않는다")
	void rollsBackGameOnWriteFailure() {
		String gameId = UUID.randomUUID().toString();
		// 같은 자리 번호 두 명 — game_players의 unique(game_id, seat) 제약을 어긴다.
		GameResult result = new GameResult(gameId, "room-1", GameMode.MULTI, new Reveal(SCENARIO, List.of()),
				List.of(guestPlayer(0, 1), guestPlayer(0, 2)));

		assertThatThrownBy(() -> writer.saveFinished(result, 1L, List.of(), STARTED_AT, FINISHED_AT))
				.isInstanceOf(DataIntegrityViolationException.class);

		assertThat(gameRepository.findById(UUID.fromString(gameId))).isEmpty();
	}
}
