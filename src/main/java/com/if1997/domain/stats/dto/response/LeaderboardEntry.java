package com.if1997.domain.stats.dto.response;

/**
 * 순위표의 한 줄 (PRD GET /leaderboard, F10b-2). rank는 서버가 1부터 차례로 매긴다.
 * nickname은 현재 회원 이름(회원 행이 없을 때는 그 판에서 쓴 이름)이고, achievedAt은 그 판이 끝난 시각(epoch 밀리초)이다.
 */
public record LeaderboardEntry(int rank, String nickname, long bestAsset, long achievedAt) {
}
