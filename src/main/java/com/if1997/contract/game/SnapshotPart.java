package com.if1997.contract.game;

/**
 * 3, 4, 6, 8, 9, 11이 구현하고 12가 모아 /state로 돌려준다.
 * key는 "room", "loop", "market", "ledger", "ranking", "chat" 중 하나다.
 */
public interface SnapshotPart {

	String key();

	Object snapshotFor(String roomId, int seat);
}
