package com.if1997.game;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;

import com.if1997.room.Room;

/** 진행 중이거나 끝난 게임의 메모리 저장소. 서버를 재시작하면 비워진다. */
@Component
public class GameRegistry {

	/** 게임과 그 게임이 열린 방. state는 room의 락 안에서만 만진다. */
	record ActiveGame(Room room, GameLoopState state) {

		String gameId() {
			return state.gameId();
		}
	}

	private final ConcurrentMap<String, ActiveGame> gamesById = new ConcurrentHashMap<>();

	void save(ActiveGame game) {
		gamesById.put(game.gameId(), game);
	}

	Optional<ActiveGame> findById(String gameId) {
		return Optional.ofNullable(gamesById.get(gameId));
	}

	void remove(ActiveGame game) {
		gamesById.remove(game.gameId(), game);
	}
}
