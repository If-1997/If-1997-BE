package com.if1997.domain.result.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Outcome;

/**
 * game_players 테이블 (PRD). userId/guestId 중 하나만 값이 있다 — Principal.type()이 USER면
 * userId=users.id, GUEST면 guestId(UUID)다 (Principal 레코드 주석과 정확히 일치).
 */
@Entity
@Table(name = "game_players")
public class GamePlayerEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "game_id")
	private UUID gameId;

	private short seat;

	@Column(name = "user_id")
	private Long userId;

	@Column(name = "guest_id")
	private UUID guestId;

	private String nickname;

	@Enumerated(EnumType.STRING)
	private GameMode mode;

	@Column(name = "final_cash")
	private long finalCash;

	@Column(name = "final_asset")
	private long finalAsset;

	private short rank;

	@Enumerated(EnumType.STRING)
	private Outcome outcome;

	@Column(name = "finished_connected")
	private boolean finishedConnected;

	protected GamePlayerEntity() {
	}

	public GamePlayerEntity(UUID gameId, int seat, Long userId, UUID guestId, String nickname, GameMode mode,
			long finalCash, long finalAsset, int rank, Outcome outcome, boolean finishedConnected) {
		this.gameId = gameId;
		this.seat = (short) seat;
		this.userId = userId;
		this.guestId = guestId;
		this.nickname = nickname;
		this.mode = mode;
		this.finalCash = finalCash;
		this.finalAsset = finalAsset;
		this.rank = (short) rank;
		this.outcome = outcome;
		this.finishedConnected = finishedConnected;
	}

	public Long id() {
		return id;
	}

	public UUID gameId() {
		return gameId;
	}

	public int seat() {
		return seat;
	}

	public Long userId() {
		return userId;
	}

	public UUID guestId() {
		return guestId;
	}

	public String nickname() {
		return nickname;
	}

	public GameMode mode() {
		return mode;
	}

	public long finalCash() {
		return finalCash;
	}

	public long finalAsset() {
		return finalAsset;
	}

	public int rank() {
		return rank;
	}

	public Outcome outcome() {
		return outcome;
	}

	public boolean finishedConnected() {
		return finishedConnected;
	}
}
