package com.if1997.contract.game;

import java.util.Optional;

import com.if1997.contract.room.RoomContext;

/**
 * gameId로 진행 중인 게임의 방(RoomContext)을 찾는다. REST 요청은 gameId만 들고 오는데 {@link Room}을
 * 그대로 공개하면 캡슐화가 깨지므로 {@link RoomContext}로만 내준다 ({@link GameRegistry}가 구현).
 * 8(주문)처럼 gameId만 아는 다른 모듈이 방 락을 얻는 통로다 — 호출하는 쪽이 자기 캐시를 따로 두지
 * 않아도 되는 이유다. 중단된 게임은 정리되자마자({@code GameRegistry.remove}) 더는 찾을 수 없지만,
 * 정상 종료된 게임은 레지스트리가 그 자리에서 바로 지우지 않아 당분간 계속 찾을 수 있다(메모리 정리는
 * 10a/10b/12의 몫) — 호출하는 쪽이 "없으면 못 찾는다"에만 기대고 "끝나면 바로 못 찾는다"에는 기대면
 * 안 된다.
 */
@FunctionalInterface
public interface GameRoomLookup {

	Optional<RoomContext> roomOf(String gameId);
}
