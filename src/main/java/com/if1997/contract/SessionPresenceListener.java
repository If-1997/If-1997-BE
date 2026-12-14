package com.if1997.contract;

import com.if1997.contract.model.Principal;

/**
 * 한 사람의 WebSocket 접속 상태가 바뀔 때 게이트웨이(2)가 알린다 (F2-3). 받는 쪽은 방 모듈(3)이 될 것이다.
 * 사람을 기준으로 알린다. 같은 사람이 탭을 여러 개 열어 세션이 여러 개여도,
 * 첫 세션이 열릴 때 한 번(onConnected), 마지막 세션이 닫힐 때 한 번(onDisconnected)만 부른다.
 * 하트비트(10초)를 놓쳐 서버가 연결을 닫은 경우도 onDisconnected로 온다.
 *
 * 어느 방에 앉은 사람인지는 게이트웨이가 모른다. 받는 쪽이 RoomRegistry에서 찾아서 처리한다.
 * 호출은 게이트웨이의 내부 락 안에서 순서대로 이뤄지므로, 오래 걸리는 일은 하지 않는다.
 * 예외를 던져도 게이트웨이는 로그만 남기고 다른 리스너를 계속 부른다.
 */
public interface SessionPresenceListener {

	/** 이 사람의 첫 세션이 열렸다. */
	void onConnected(Principal principal);

	/** 이 사람의 마지막 세션이 닫혔다. 이제 어떤 연결도 없다. */
	void onDisconnected(Principal principal);
}
