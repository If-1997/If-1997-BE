package com.if1997.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import com.if1997.content.ContentService;
import com.if1997.contract.fake.FixedRoomContext;
import com.if1997.contract.fake.RecordingRoomBroadcaster;
import com.if1997.contract.fake.RecordingRoomBroadcaster.Sent;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.Phase;
import com.if1997.contract.model.Reveal;
import com.if1997.engine.StockPriceEngine;
import com.if1997.market.dto.CandlePayload;
import com.if1997.market.dto.NewsPublishedPayload;
import com.if1997.market.dto.RumorReceivedPayload;

class MarketPhaseListenerTest {

	private final RecordingRoomBroadcaster broadcaster = new RecordingRoomBroadcaster();
	private final ContentService contentService =
			new ContentService(new ObjectMapper(), new CompanyService(new ObjectMapper()));
	private final MarketPhaseListener listener =
			new MarketPhaseListener(new StockPriceEngine(), contentService, broadcaster);

	private List<Sent> sentOfType(String type) {
		return broadcaster.sent().stream().filter(sent -> sent.type().equals(type)).toList();
	}

	@Test
	void NEWS_단계가_시작되면_뉴스_2개가_방_전체에_정확히_1번_간다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		List<Sent> sent = sentOfType(MarketEvents.NEWS_PUBLISHED);
		assertThat(sent).hasSize(1);
		Sent newsSent = sent.get(0);
		assertThat(newsSent.seat()).isNull();
		assertThat(newsSent.roomId()).isEqualTo(FixedRoomContext.ROOM_ID);
		NewsPublishedPayload payload = (NewsPublishedPayload) newsSent.payload();
		assertThat(payload.turn()).isEqualTo(1);
		assertThat(payload.news()).hasSize(2);
		assertThat(payload.startPrices()).hasSize(6);
		payload.startPrices().values().forEach(price -> assertThat(price).isGreaterThan(0L));
	}

	@Test
	void 각_자리는_자기_소문_1개만_자기_seat_번호로만_받는다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		listener.onPhaseStart(room, 1, Phase.NEWS);

		List<Sent> sent = sentOfType(MarketEvents.RUMOR_RECEIVED);
		assertThat(sent).hasSize(2);
		Set<Integer> seats = sent.stream().map(Sent::seat).collect(Collectors.toSet());
		assertThat(seats).containsExactlyInAnyOrder(0, 1);
		for (Sent s : sent) {
			RumorReceivedPayload payload = (RumorReceivedPayload) s.payload();
			assertThat(payload.turn()).isEqualTo(1);
			assertThat(payload.text()).isNotBlank();
		}
	}

	@Test
	void RumorReceivedPayload는_turn과_text_필드만_가진다() {
		RecordComponent[] components = RumorReceivedPayload.class.getRecordComponents();

		assertThat(components).extracting(RecordComponent::getName).containsExactlyInAnyOrder("turn", "text");
	}

	@Test
	void onPlaybackTick이_호출될_때마다_CANDLE이_정확히_1개_전송되고_52번_호출되면_그_턴_전체가_공개된다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		for (int week = 1; week <= 52; week++) {
			listener.onPlaybackTick(room, 1, week);
		}

		List<Sent> sent = sentOfType(MarketEvents.CANDLE);
		assertThat(sent).hasSize(52);
		for (int week = 1; week <= 52; week++) {
			CandlePayload payload = (CandlePayload) sent.get(week - 1).payload();
			assertThat(payload.turn()).isEqualTo(1);
			assertThat(payload.week()).isEqualTo(week);
			assertThat(payload.companies()).hasSize(6);
		}
	}

	@Test
	void 아직_공개되지_않은_주차를_조회하면_예외가_나고_방금_공개된_주차는_정상적으로_나온다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1))
				.isInstanceOf(IllegalStateException.class);

		listener.onPlaybackTick(room, 1, 1);
		assertThat(listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isGreaterThanOrEqualTo(0L);

		assertThatThrownBy(() -> listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 2))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 부도_여부도_아직_공개되지_않은_주차를_조회하면_예외가_나고_방금_공개된_주차는_정상적으로_나온다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		assertThatThrownBy(() -> listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1))
				.isInstanceOf(IllegalStateException.class);

		listener.onPlaybackTick(room, 1, 1);
		assertThat(listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isFalse();

		assertThatThrownBy(() -> listener.isDefaulted(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 2))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void pick은_같은_키면_항상_같은_값을_고른다() {
		List<String> candidates = List.of("a", "b", "c", "d", "e");

		String first = MarketPhaseListener.pick(candidates, 3, "TAESAN", Direction.UP);
		String second = MarketPhaseListener.pick(candidates, 3, "TAESAN", Direction.UP);

		assertThat(first).isEqualTo(second);
	}

	@Test
	void reveal은_시나리오와_모든_턴_모든_자리의_소문_진위를_정확히_돌려준다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");

		Reveal reveal = listener.reveal(FixedRoomContext.ROOM_ID);

		assertThat(reveal.scenario()).isNotNull();
		assertThat(reveal.rumors()).hasSize(10 * 2);
		Set<String> turnSeatPairs = reveal.rumors().stream()
				.map(r -> r.turn() + ":" + r.seat())
				.collect(Collectors.toSet());
		assertThat(turnSeatPairs).hasSize(20);
		reveal.rumors().forEach(r -> assertThat(r.seat()).isIn(0, 1));
	}

	@Test
	void onGameEnd_이후에도_revealedClose와_reveal이_계속_동작한다() {
		FixedRoomContext room = FixedRoomContext.twoPlayers();
		listener.onGameStart(room, "game-1");
		listener.onPlaybackTick(room, 1, 1);

		listener.onGameEnd(room, false);

		assertThat(listener.revealedClose(FixedRoomContext.ROOM_ID, "NEULBOM", 1, 1)).isGreaterThanOrEqualTo(0L);
		assertThat(listener.reveal(FixedRoomContext.ROOM_ID)).isNotNull();
	}
}
