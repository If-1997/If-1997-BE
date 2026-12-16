package com.if1997.domain.game.service;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.if1997.contract.event.SessionPresenceListener;
import com.if1997.contract.event.SessionPresenceOrder;
import com.if1997.contract.model.Principal;

/**
 * GameLoopService가 SessionPresenceListener를 대신 구현한다 (F12-2). 따로 떼어낸 이유는
 * GameLoopService가 RoomCloseListener도 구현하고 있어서, 거기에 @Order를 붙이면
 * SessionPresenceListener 순서뿐 아니라 RoomCloseListener 순서(ChatService, StompRoomBroadcaster와
 * 같이 정렬됨)에도 끼어들어 의도치 않은 부작용이 생기기 때문이다(리뷰에서 지적됨). 이 클래스는
 * SessionPresenceListener 하나만 구현하므로 @Order가 그 정렬에만 영향을 준다.
 */
@Component
@Order(SessionPresenceOrder.GAME_LOOP)
class GameLoopPresenceListener implements SessionPresenceListener {

	private final GameLoopService gameLoopService;

	GameLoopPresenceListener(GameLoopService gameLoopService) {
		this.gameLoopService = gameLoopService;
	}

	@Override
	public void onConnected(Principal principal, String roomId) {
		gameLoopService.reevaluateReadiness(principal, roomId);
	}

	@Override
	public void onDisconnected(Principal principal, String roomId) {
		gameLoopService.reevaluateReadiness(principal, roomId);
	}
}
