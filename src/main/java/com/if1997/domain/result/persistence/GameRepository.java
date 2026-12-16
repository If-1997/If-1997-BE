package com.if1997.domain.result.persistence;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.if1997.domain.result.entity.GameEntity;

interface GameRepository extends JpaRepository<GameEntity, UUID> {
}
