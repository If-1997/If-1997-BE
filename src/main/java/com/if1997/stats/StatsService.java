package com.if1997.stats;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.contract.model.GameMode;
import com.if1997.stats.StatsQueryRepository.BestGame;
import com.if1997.stats.StatsQueryRepository.Summary;
import com.if1997.stats.dto.LeaderboardEntry;
import com.if1997.stats.dto.MyStatsResponse;
import com.if1997.stats.dto.RecentGameEntry;

/** 10b 기록 조회·순위표. DB에 저장된 결과를 읽기만 한다. */
@Service
public class StatsService {

	static final int RECENT_GAMES = 10;

	private final StatsQueryRepository repository;

	StatsService(StatsQueryRepository repository) {
		this.repository = repository;
	}

	/**
	 * 합계와 최근 판 목록을 쿼리 두 번으로 읽는다. 그 사이에 새 판이 저장되면 합계와 목록이 한 판 어긋날 수 있지만
	 * (기본 격리 수준은 문장마다 따로 읽는다), 다음 조회에서 맞으므로 격리 수준을 올리지 않는다.
	 */
	@Transactional(readOnly = true)
	public MyStatsResponse myStats(long userId, GameMode mode) {
		Summary summary = repository.summaryOf(userId, mode);
		List<RecentGameEntry> recent = repository.recentGamesOf(userId, mode, RECENT_GAMES).stream()
				.map(game -> new RecentGameEntry(game.gameId().toString(), game.finishedAt().toEpochMilli(),
						game.finalAsset(), game.rank(), game.outcome()))
				.toList();
		return new MyStatsResponse(summary.plays(), summary.wins(), summary.bestAsset(), recent);
	}

	/** 순위는 쿼리가 돌려준 순서대로 1부터 매긴다. 같은 금액이어도 먼저 달성한 사람이 앞 순위다. */
	@Transactional(readOnly = true)
	public List<LeaderboardEntry> leaderboard(GameMode mode, int limit) {
		List<BestGame> best = repository.topBestGames(mode, limit);
		List<LeaderboardEntry> entries = new ArrayList<>(best.size());
		for (int i = 0; i < best.size(); i++) {
			BestGame game = best.get(i);
			entries.add(new LeaderboardEntry(i + 1, game.nickname(), game.finalAsset(),
					game.finishedAt().toEpochMilli()));
		}
		return entries;
	}
}
