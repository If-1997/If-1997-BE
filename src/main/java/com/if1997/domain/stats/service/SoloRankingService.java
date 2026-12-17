package com.if1997.domain.stats.service;

import static com.if1997.contract.model.GameRules.STARTING_CASH;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.domain.stats.dto.response.HallResponse;
import com.if1997.domain.stats.dto.response.HallResponse.Entry;
import com.if1997.domain.stats.dto.response.SoloRanks;
import com.if1997.domain.stats.dto.response.SoloRanks.Standing;
import com.if1997.domain.stats.repository.StatsQueryRepository;
import com.if1997.domain.stats.repository.StatsQueryRepository.SoloBest;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class SoloRankingService {

	private static final int TOP = 50;
	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	private static final OffsetDateTime BEGINNING = startOf(YearMonth.of(1970, 1));
	private final StatsQueryRepository repository;
	private final Clock clock;

	public SoloRankingService(StatsQueryRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	public HallResponse hall(Long viewer, String period, String month) {
		YearMonth now = YearMonth.now(clock.withZone(SEOUL));
		YearMonth selected;
		try {
			selected = month == null ? now : YearMonth.parse(month);
		} catch (DateTimeException e) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		if (selected.isAfter(now) || selected.getYear() < 1) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		YearMonth january = selected.withMonth(1);
		var rows = switch (period) {
			case "MONTH" -> repository.soloBests(startOf(selected), startOf(selected.plusMonths(1)), viewer, TOP, null);
			case "YEAR" -> repository.soloBests(startOf(january), startOf(january.plusYears(1)), viewer, TOP, null);
			case "ALL" -> repository.soloBests(BEGINNING, startOf(YearMonth.of(9999, 12)), viewer, TOP, null);
			default -> throw new ApiException(ErrorCode.INVALID_REQUEST);
		};
		var entries = rows.stream().limit(TOP).map(SoloRankingService::entry).toList();
		long participants = rows.isEmpty() ? 0 : rows.getFirst().participants();
		Entry mine = rows.stream().filter(row -> viewer != null && row.memberId() == viewer)
				.map(SoloRankingService::entry).findFirst().orElse(null);
		BigDecimal top = mine == null ? null : BigDecimal.valueOf(mine.rank()).movePointRight(2)
				.divide(BigDecimal.valueOf(participants), 1, RoundingMode.HALF_UP);
		return new HallResponse(period, selected.toString(), now.toString(), participants, entries, mine, top, viewer != null);
	}

	private static Entry entry(SoloBest best) {
		BigDecimal rate = BigDecimal.valueOf(best.asset() - STARTING_CASH).movePointRight(2)
				.divide(BigDecimal.valueOf(STARTING_CASH), 2, RoundingMode.HALF_UP);
		return new Entry(best.rank(), best.nickname(), best.asset(), rate, best.finishedAt().toEpochMilli());
	}

	private static OffsetDateTime startOf(YearMonth month) {
		return month.atDay(1).atStartOfDay(SEOUL).toOffsetDateTime();
	}

	public Optional<SoloRanks> result(long viewer, UUID gameId) {
		return repository.soloFinish(viewer, gameId).map(finish -> {
			YearMonth month = YearMonth.from(finish.atZoneSameInstant(SEOUL));
			// DB의 마이크로초 정밀도에 맞춰 이번 판의 종료 시각까지 포함한다.
			OffsetDateTime end = finish.plusNanos(1_000);
			OffsetDateTime start = startOf(month);
			SoloBest monthly = mine(viewer, start, end);
			SoloBest yearly = mine(viewer, startOf(month.withMonth(1)), end);
			SoloBest all = mine(viewer, BEGINNING, end);
			boolean best = gameId.equals(all.gameId()) && all.runnerUp() != null && all.asset() > all.runnerUp();
			long rise = 0;
			if (gameId.equals(monthly.gameId()) && monthly.runnerUp() != null) {
				long before = repository.soloBests(start, end, viewer, 0, gameId).getFirst().rank();
				rise = Math.max(0, before - monthly.rank());
			}
			return new SoloRanks(month.toString(), standing(monthly), standing(yearly), standing(all), rise, best);
		});
	}

	private SoloBest mine(long viewer, OffsetDateTime start, OffsetDateTime end) {
		return repository.soloBests(start, end, viewer, 0, null).getFirst();
	}

	private static Standing standing(SoloBest best) {
		return new Standing(best.rank(), best.participants());
	}
}
