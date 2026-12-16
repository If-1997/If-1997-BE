package com.if1997.contract.event;

import com.if1997.contract.model.Principal;

/**
 * 한 사람의 WebSocket 접속 상태가 바뀔 때 게이트웨이(2)가 알린다 (F2-3). 받는 쪽은 방 모듈(3)이 될 것이다.
 * 같은 방의 같은 사람을 기준으로 알린다. 같은 사람이 탭을 여러 개 열어 세션이 여러 개여도,
 * 첫 세션이 열릴 때 한 번(onConnected), 마지막 세션이 닫힐 때 한 번(onDisconnected)만 부른다.
 * 하트비트(10초)를 놓쳐 서버가 연결을 닫은 경우도 onDisconnected로 온다.
 *
 * 접속 시 확인한 방 ID를 전달한다. 방이 없는 기존 클라이언트의 연결은 null이다.
 * 게이트웨이는 세션을 세는 전역 락은 짧게만 쥐고, 리스너는 그 사람 전용 락 안에서 부른다 — 그래서
 * 리스너가 방 락을 잡거나 방송을 보내는 등 오래 걸리는 일을 해도, 다른 사람의 접속·해제 처리는
 * 막히지 않는다. 같은 사람의 onConnected/onDisconnected는 그 사람 전용 락 덕분에 "세기 + 알리기"가
 * 하나의 순서로 묶여 지켜지지만, 서로 다른 사람의 호출은 거의 동시에 일어날 수 있다 — 방마다 다른
 * 자리를 다루는 리스너라면 자기 방 락으로 충분히 안전해야 한다.
 * 예외를 던져도 게이트웨이는 로그만 남기고 다른 리스너를 계속 부른다.
 */
public interface SessionPresenceListener {

	/** 이 사람의 첫 세션이 열렸다. */
	void onConnected(Principal principal, String roomId);

	/** 이 사람의 마지막 세션이 닫혔다. 이제 어떤 연결도 없다. */
	void onDisconnected(Principal principal, String roomId);
}
