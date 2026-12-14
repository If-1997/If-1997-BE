package com.if1997.result;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface GameRepository extends JpaRepository<GameEntity, UUID> {
}
