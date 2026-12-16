package com.if1997.gateway.transport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.if1997.contract.fake.RecordingRoomBroadcaster;

/**
 * 컨텍스트를 띄우는 게이트웨이 테스트에서 방송기를 가짜로 바꾼다.
 * 진짜 StompRoomBroadcaster는 그대로 빈으로 있지만, RoomBroadcaster를 받는 쪽에는 이 가짜가 먼저 주입된다(@Primary).
 * 그래서 방 입장·퇴장 같은 이벤트가 구독자에게 새어 들어가 테스트의 수신 개수를 흔들지 않고,
 * 보낸 이벤트는 {@link RecordingRoomBroadcaster#sent()}로 확인할 수 있다.
 */
@TestConfiguration
public class RecordingBroadcasterConfig {

	@Bean
	@Primary
	RecordingRoomBroadcaster recordingRoomBroadcaster() {
		return new RecordingRoomBroadcaster();
	}
}
