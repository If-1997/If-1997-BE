package com.if1997.domain.result.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.if1997.domain.result.entity.TradeEntity;

interface TradeRepository extends JpaRepository<TradeEntity, Long> {

	List<TradeEntity> findByGameId(UUID gameId);
}
