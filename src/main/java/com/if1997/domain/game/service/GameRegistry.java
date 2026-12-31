package com.if1997.domain.game.service;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;

import com.if1997.contract.game.GameRoomLookup;
import com.if1997.contract.room.RoomAccess;
import com.if1997.contract.room.RoomContext;

/** 진행 중이거나 끝난 게임의 메모리 저장소. 서버를 재시작하면 비워진다. */
@Component
public class GameRegistry implements GameRoomLookup {

	/** 게임과 그 게임이 열린 방. state는 room의 락 안에서만 만진다. */
	record ActiveGame(RoomAccess.View room, GameLoopState state) {

		String gameId() {
			return state.gameId();
		}
	}

	private final ConcurrentMap<String, ActiveGame> gamesById = new ConcurrentHashMap<>();
	/** 방 하나에는 게임이 하나만 열린다 (시작은 LOBBY에서 한 번뿐). */
	private final ConcurrentMap<String, ActiveGame> gamesByRoomId = new ConcurrentHashMap<>();

	void save(ActiveGame game) {
		gamesById.put(game.gameId(), game);
		gamesByRoomId.put(game.room().roomId(), game);
	}

	Optional<ActiveGame> findById(String gameId) {
		return Optional.ofNullable(gamesById.get(gameId));
	}

	Optional<ActiveGame> findByRoomId(String roomId) {
		return Optional.ofNullable(gamesByRoomId.get(roomId));
	}

	/**
	 * 이 방에서 열린 게임의 id. 게임을 시작한 적이 없거나 정리됐으면 비어 있다.
	 * 정상 종료된 싱글은 보관 기한 동안 id가 남는다. 멀티는 종료 시 바로 제거한다. 진행 중인지는 부르는 쪽이 방 상태(PLAYING)로 확인한다.
	 */
	public Optional<String> gameIdOfRoom(String roomId) {
		return findByRoomId(roomId).map(ActiveGame::gameId);
	}

	void remove(ActiveGame game) {
		gamesById.remove(game.gameId(), game);
		gamesByRoomId.remove(game.room().roomId(), game);
	}

	@Override
	public Optional<RoomContext> roomOf(String gameId) {
		return findById(gameId).map(ActiveGame::room);
	}
}
