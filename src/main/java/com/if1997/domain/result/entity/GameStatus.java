package com.if1997.domain.result.entity;

/** games.status (PRD). 10a는 FINISHED·ABORTED만 쓴다 — PLAYING 행을 쓰는 것은 이번 범위 밖(서버 재시작 정리, 후속 이슈)이다. */
public enum GameStatus {
	PLAYING,
	FINISHED,
	ABORTED
}
