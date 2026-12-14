package com.if1997.result;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.CrisisSeverity;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.RecoverySpeed;

/**
 * games 테이블 (PRD). id는 DB가 생성하지 않고 애플리케이션이 gameId(UUID 문자열)로 직접 채운다 — H2
 * 테스트 프로파일은 Postgres 전용 gen_random_uuid()를 지원하지 않는다.
 * seed/crisis/recovery/boomSector는 중단(ABORTED)된 판이면 null이다 — 시장 공개(6)가 이미 상태를 지워서 알 수 없다.
 */
@Entity
@Table(name = "games")
public class GameEntity {

	@Id
	private UUID id;

	@Enumerated(EnumType.STRING)
	private GameMode mode;

	private Long seed;

	@Enumerated(EnumType.STRING)
	private CrisisSeverity crisis;

	@Enumerated(EnumType.STRING)
	private RecoverySpeed recovery;

	@Column(name = "boom_sector")
	@Enumerated(EnumType.STRING)
	private BoomSector boomSector;

	@Enumerated(EnumType.STRING)
	private GameStatus status;

	@Column(name = "started_at")
	private Instant startedAt;

	@Column(name = "finished_at")
	private Instant finishedAt;

	protected GameEntity() {
	}

	public GameEntity(UUID id, GameMode mode, Long seed, CrisisSeverity crisis, RecoverySpeed recovery,
			BoomSector boomSector, GameStatus status, Instant startedAt, Instant finishedAt) {
		this.id = id;
		this.mode = mode;
		this.seed = seed;
		this.crisis = crisis;
		this.recovery = recovery;
		this.boomSector = boomSector;
		this.status = status;
		this.startedAt = startedAt;
		this.finishedAt = finishedAt;
	}

	public UUID id() {
		return id;
	}

	public GameMode mode() {
		return mode;
	}

	public Long seed() {
		return seed;
	}

	public CrisisSeverity crisis() {
		return crisis;
	}

	public RecoverySpeed recovery() {
		return recovery;
	}

	public BoomSector boomSector() {
		return boomSector;
	}

	public GameStatus status() {
		return status;
	}

	public Instant startedAt() {
		return startedAt;
	}

	public Instant finishedAt() {
		return finishedAt;
	}
}
