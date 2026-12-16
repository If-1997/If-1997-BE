package com.if1997.gateway.transport;

/** 서버가 클라이언트로 보내는 목적지. 방송기와 오류 전송기가 같은 값을 쓰도록 한 곳에 둔다. */
final class GatewayDestinations {

	/** 방 전체 이벤트. 뒤에 roomId를 붙인다. */
	static final String ROOM_TOPIC_PREFIX = "/topic/rooms/";
	/** 한 사람에게만 가는 이벤트. convertAndSendToUser가 /user/{이름} 접두어를 붙여 준다. */
	static final String USER_EVENTS_QUEUE = "/queue/events";

	private GatewayDestinations() {
	}
}
