package com.if1997.contract.model;

/** 한 턴 안의 단계. NEWS → TRADING → PLAYBACK 순서로 흐른다 (PRD "턴 진행 상태"). */
public enum Phase {
	NEWS,
	TRADING,
	PLAYBACK
}
