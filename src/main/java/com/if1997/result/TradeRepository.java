package com.if1997.result;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface TradeRepository extends JpaRepository<TradeEntity, Long> {

	List<TradeEntity> findByGameId(UUID gameId);
}
