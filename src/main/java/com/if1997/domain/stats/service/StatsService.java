package com.if1997.domain.stats.service;

import static com.if1997.contract.model.GameRules.STARTING_CASH;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.contract.model.GameMode;
import com.if1997.domain.stats.dto.response.LeaderboardEntry;
import com.if1997.domain.stats.dto.response.MyStatsResponse;
import com.if1997.domain.stats.dto.response.RecentGameEntry;
import com.if1997.domain.stats.repository.StatsQueryRepository;
import com.if1997.domain.stats.repository.StatsQueryRepository.BestGame;
import com.if1997.domain.stats.repository.StatsQueryRepository.Summary;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/** 10b 기록 조회·순위표. DB에 저장된 결과를 읽기만 한다. */
@Service
public class StatsService {

	private final StatsQueryRepository repository;

	StatsService(StatsQueryRepository repository) {
		this.repository = repository;
	}

	/** 비동기 저장 중에도 통계와 목록은 같은 시점에 읽는다. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public MyStatsResponse myStats(long userId, GameMode mode, int page, int size) {
		if (page < 0 || size < 1 || size > 100) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		Summary summary = repository.summaryOf(userId, mode);
		boolean multi = mode == GameMode.MULTI;
		long plays = summary.plays();
		long offset = (long) page * size;
		List<RecentGameEntry> records = offset >= plays ? List.of() :
				repository.gamesOf(userId, mode, size, offset).stream().map(game -> {
					long profit = game.finalAsset() - STARTING_CASH;
					return new RecentGameEntry(game.gameId().toString(), game.finishedAt().toEpochMilli(),
							game.finalAsset(), profit, percent(BigDecimal.valueOf(profit), BigDecimal.valueOf(STARTING_CASH)),
							multi ? game.rank() : null, game.outcome());
				}).toList();

		// 모든 판의 시작 금액이 같다. 판별 수익률을 반올림하기 전에 전체 평균을 구한다.
		BigDecimal count = BigDecimal.valueOf(plays);
		BigDecimal invested = count.multiply(BigDecimal.valueOf(STARTING_CASH));
		BigDecimal average = plays == 0 ? null : percent(summary.assets().subtract(invested), invested);
		BigDecimal winRate = multi && plays > 0 ? percent(BigDecimal.valueOf(summary.wins()), count) : null;
		return new MyStatsResponse(mode, page, size, Math.ceilDiv(plays, size), plays, summary.bestAsset(),
				average, multi ? summary.wins() : null, winRate, records);
	}

	private static BigDecimal percent(BigDecimal amount, BigDecimal base) {
		return amount.movePointRight(2).divide(base, 2, RoundingMode.HALF_UP);
	}

	/** 순위는 쿼리가 돌려준 순서대로 1부터 매긴다. 같은 금액이어도 먼저 달성한 사람이 앞 순위다. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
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
