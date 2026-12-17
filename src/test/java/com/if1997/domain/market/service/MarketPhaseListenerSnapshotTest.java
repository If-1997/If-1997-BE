package com.if1997.domain.market.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.if1997.contract.fake.FixedRoomContext;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.game.GameScriptGenerator;
import com.if1997.contract.model.GameScript;
import com.if1997.contract.model.Phase;
import com.if1997.domain.content.ContentService;
import com.if1997.domain.engine.ScenarioConfig;
import com.if1997.domain.engine.StockPriceEngine;
import com.if1997.domain.market.dto.event.NewsPublishedPayload;
import com.if1997.domain.market.dto.event.RumorReceivedPayload;
import com.if1997.domain.market.dto.response.MarketSnapshot;

class MarketPhaseListenerSnapshotTest {

	private static final long FIXED_SEED = 42L;
	private static final int WEEKS_PER_TURN = 52;

	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final ContentService contentService =
			new ContentService(new ObjectMapper(), new CompanyService(new ObjectMapper()));

	private MarketPhaseListener listenerWithSeed(long seed) {
		StockPriceEngine engine = new StockPriceEngine();
		GameScriptGenerator fixedSeedGenerator = (ignoredSeed, seatCount) -> engine.generate(seed, seatCount);
		return new MarketPhaseListener(fixedSeedGenerator, contentService, broadcaster, new ScenarioConfig(), new SimpleMeterRegistry());
	}

	private MarketPhaseListener listener() {
		return listenerWithSeed(FIXED_SEED);
	}

	private List<Sent> sentOfType(String type) {
		return broadcaster.sent().stream().filter(sent -> sent.type().equals(type)).toList();
	}

	@Test
	@DisplayName("key는 market이다")
	void keyIsMarket() {
		assertThat(listener().key()).isEqualTo("market");
	}

	@Test
	@DisplayName("지금 턴·단계를 그대로 담는다")
	void snapshotReflectsCurrentTurnAndPhase() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		MarketSnapshot snapshot = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);
		assertThat(snapshot.currentTurn()).isEqualTo(1);
		assertThat(snapshot.currentPhase()).isEqualTo(Phase.NEWS);
	}

	@Test
	@DisplayName("공개된 주봉까지만 담고, 아직 안 지난 주차는 넣지 않는다")
	void revealedCandlesOnlyIncludeWeeksAlreadyRevealed() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		for (int week = 1; week <= 10; week++) {
			listener.onPlaybackTick(room, 1, week);
		}

		MarketSnapshot snapshot = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);
		assertThat(snapshot.revealedCandles()).hasSize(10);
		assertThat(snapshot.revealedCandles()).extracting(c -> c.week()).containsExactlyElementsOf(
				java.util.stream.IntStream.rangeClosed(1, 10).boxed().toList());
	}

	@Test
	@DisplayName("게임을 막 시작해 아직 지켜보기 전이면 공개된 주봉이 없다")
	void revealedCandlesIsEmptyBeforeAnyPlayback() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		MarketSnapshot snapshot = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);

		assertThat(snapshot.revealedCandles()).isEmpty();
	}

	@Test
	@DisplayName("지난 뉴스는 실제로 방송된 NEWS_PUBLISHED와 완전히 같다")
	void pastNewsMatchesWhatWasActuallyBroadcast() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		NewsPublishedPayload broadcasted = (NewsPublishedPayload) sentOfType(MarketEvents.NEWS_PUBLISHED)
				.getFirst().payload();
		MarketSnapshot snapshot = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);

		assertThat(snapshot.news()).containsExactly(broadcasted);
	}

	@Test
	@DisplayName("내가 받은 소문만 담고, 다른 자리가 받은 소문과는 다르다")
	void myRumorsOnlyIncludeMineAndDifferFromOtherSeats() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		List<Sent> rumorsSent = sentOfType(MarketEvents.RUMOR_RECEIVED);
		RumorReceivedPayload sentToSeat0 = (RumorReceivedPayload) rumorsSent.stream()
				.filter(s -> s.seat() == 0).findFirst().orElseThrow().payload();
		RumorReceivedPayload sentToSeat1 = (RumorReceivedPayload) rumorsSent.stream()
				.filter(s -> s.seat() == 1).findFirst().orElseThrow().payload();

		MarketSnapshot snapshotForSeat0 = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);
		MarketSnapshot snapshotForSeat1 = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 1);

		assertThat(snapshotForSeat0.myRumors()).containsExactly(sentToSeat0);
		assertThat(snapshotForSeat1.myRumors()).containsExactly(sentToSeat1);
	}

	@Test
	@DisplayName("내 자리가 아니면(모르는 seat) 소문이 비어 있다")
	void myRumorsIsEmptyForASeatNotInTheGame() {
		MarketPhaseListener listener = listener();
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onPhaseStart(room, 1, Phase.NEWS);

		MarketSnapshot snapshot = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 99);

		assertThat(snapshot.myRumors()).isEmpty();
	}

	@Test
	@DisplayName("부도는 공개된 주차를 지난 뒤부터만 보이고, 아직 지나지 않았으면 숨긴다 (S2)")
	void defaultedCompaniesOnlyAppearAfterTheirDefaultWeekIsRevealed() {
		long seedWithDefault = -1;
		String defaultedCompany = null;
		int defaultWeek = -1;
		for (long seed = 0; seed < 500; seed++) {
			GameScript script = new StockPriceEngine().generate(seed, 2);
			if (!script.defaults().isEmpty()) {
				seedWithDefault = seed;
				Map.Entry<String, Integer> entry = script.defaults().entrySet().iterator().next();
				defaultedCompany = entry.getKey();
				defaultWeek = entry.getValue();
				break;
			}
		}
		assertThat(seedWithDefault).as("500개 seed 안에서 부도가 한 번도 안 나서 검증 못 함").isNotEqualTo(-1);

		MarketPhaseListener listener = listenerWithSeed(seedWithDefault);
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		int turn = ((defaultWeek - 1) / WEEKS_PER_TURN) + 1;
		int localWeek = ((defaultWeek - 1) % WEEKS_PER_TURN) + 1;
		for (int week = 1; week < localWeek; week++) {
			listener.onPlaybackTick(room, turn, week);
		}
		MarketSnapshot beforeDefault = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);
		assertThat(beforeDefault.defaultedCompanies()).doesNotContain(defaultedCompany);

		listener.onPlaybackTick(room, turn, localWeek);
		MarketSnapshot afterDefault = (MarketSnapshot) listener.snapshotFor(FixedRoomContext.ROOM_ID, 0);
		assertThat(afterDefault.defaultedCompanies()).contains(defaultedCompany);
	}

	@Test
	@DisplayName("시작하지 않은 방이면 null을 돌려준다")
	void snapshotForUnknownRoomIsNull() {
		assertThat(listener().snapshotFor("missing-room", 0)).isNull();
	}
}
