package com.if1997.domain.result.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.if1997.domain.result.entity.GamePlayerEntity;

interface GamePlayerRepository extends JpaRepository<GamePlayerEntity, Long> {

	List<GamePlayerEntity> findByGameId(UUID gameId);
}
