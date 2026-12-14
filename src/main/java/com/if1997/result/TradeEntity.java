package com.if1997.result;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.if1997.contract.model.Side;

/**
 * trades 테이블 (PRD). createdAt은 그 거래의 실제 시각이 아니라 이 게임의 finishedAt을 그대로 쓴다 —
 * {@link com.if1997.contract.model.Trade}에 생성 시각이 없어서 v1은 정밀도를 희생한다(PR에 한계로 명시).
 */
@Entity
@Table(name = "trades")
public class TradeEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "game_id")
	private UUID gameId;

	private short seat;

	private short turn;

	private Short week;

	@Column(name = "company_code")
	private String companyCode;

	@Enumerated(EnumType.STRING)
	private Side side;

	private int quantity;

	private long price;

	private long fee;

	private boolean emergency;

	@Column(name = "created_at")
	private Instant createdAt;

	protected TradeEntity() {
	}

	public TradeEntity(UUID gameId, int seat, int turn, Integer week, String companyCode, Side side, int quantity,
			long price, long fee, boolean emergency, Instant createdAt) {
		this.gameId = gameId;
		this.seat = (short) seat;
		this.turn = (short) turn;
		this.week = week == null ? null : week.shortValue();
		this.companyCode = companyCode;
		this.side = side;
		this.quantity = quantity;
		this.price = price;
		this.fee = fee;
		this.emergency = emergency;
		this.createdAt = createdAt;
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

	public int turn() {
		return turn;
	}

	public Integer week() {
		return week == null ? null : week.intValue();
	}

	public String companyCode() {
		return companyCode;
	}

	public Side side() {
		return side;
	}

	public int quantity() {
		return quantity;
	}

	public long price() {
		return price;
	}

	public long fee() {
		return fee;
	}

	public boolean emergency() {
		return emergency;
	}

	public Instant createdAt() {
		return createdAt;
	}
}
