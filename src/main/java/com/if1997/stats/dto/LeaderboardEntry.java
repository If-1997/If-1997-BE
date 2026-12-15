package com.if1997.stats.dto;

/**
 * 순위표의 한 줄 (PRD GET /leaderboard, F10b-2). rank는 서버가 1부터 차례로 매긴다.
 * nickname은 최고 자산을 낸 그 판에서 쓴 이름이고, achievedAt은 그 판이 끝난 시각(epoch 밀리초)이다.
 */
public record LeaderboardEntry(int rank, String nickname, long bestAsset, long achievedAt) {
}
