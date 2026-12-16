package com.if1997.domain.game.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;

import com.if1997.contract.event.SessionPresenceOrder;

/**
 * GameLoopService는 RoomCloseListener도 구현하므로, @Order를 거기 직접 붙이면 RoomCloseListener
 * 순서(ChatService, StompRoomBroadcaster와 같이 정렬됨)에도 끼어드는 부작용이 생긴다(리뷰에서 지적됨).
 * SessionPresenceListener 순서는 별도 클래스(GameLoopPresenceListener)에만 둬야 한다는 걸 지킨다.
 */
class GameLoopServiceOrderTest {

	@Test
	@DisplayName("GameLoopService 자체에는 @Order가 없다 (RoomCloseListener 순서에 끼어들지 않음)")
	void gameLoopServiceItselfHasNoOrderAnnotation() {
		assertThat(AnnotationUtils.findAnnotation(GameLoopService.class, Order.class)).isNull();
	}

	@Test
	@DisplayName("GameLoopPresenceListener에만 SessionPresenceListener 순서가 붙는다")
	void gameLoopPresenceListenerHasTheSessionPresenceOrder() {
		Order order = AnnotationUtils.findAnnotation(GameLoopPresenceListener.class, Order.class);

		assertThat(order).isNotNull();
		assertThat(order.value()).isEqualTo(SessionPresenceOrder.GAME_LOOP);
	}
}
