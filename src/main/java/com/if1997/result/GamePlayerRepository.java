package com.if1997.result;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface GamePlayerRepository extends JpaRepository<GamePlayerEntity, Long> {

	List<GamePlayerEntity> findByGameId(UUID gameId);
}
