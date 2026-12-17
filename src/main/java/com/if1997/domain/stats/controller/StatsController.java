package com.if1997.domain.stats.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.domain.stats.dto.response.HallResponse;
import com.if1997.domain.stats.dto.response.LeaderboardEntry;
import com.if1997.domain.stats.dto.response.MyStatsResponse;
import com.if1997.domain.stats.dto.response.SoloRanks;
import com.if1997.domain.stats.service.SoloRankingService;
import com.if1997.domain.stats.service.StatsService;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;

/**
 * 내 기록과 순위표 (모듈 10b).
 * 쿼리 파라미터는 문자열로 받아 직접 검사한다. 타입으로 받으면 값이 없거나 틀렸을 때 Spring이 먼저 거절해서
 * PRD의 { code, message } 모양으로 나가지 않는다.
 */
@RestController
@RequestMapping("/api")
public class StatsController {

	static final int LEADERBOARD_MAX_LIMIT = 50;

	private final StatsService statsService;
	private final SoloRankingService solo;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public StatsController(StatsService statsService, CurrentPrincipalProvider currentPrincipalProvider,
			SoloRankingService solo) {
		this.solo = solo;
		this.statsService = statsService;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	/** 내 기록 (F10b-1). 회원만 볼 수 있고 손님은 LOGIN_REQUIRED다. 로그인 여부를 요청 값보다 먼저 본다. */
	@GetMapping("/me/stats")
	public MyStatsResponse myStats(@RequestParam(name = "mode", required = false) String mode,
			@RequestParam(name = "page", required = false) String page,
			@RequestParam(name = "size", required = false) String size) {
		Principal principal = currentPrincipalProvider.current();
		if (principal.type() != PrincipalType.USER) {
			throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		}
		return statsService.myStats(Long.parseLong(principal.id()), modeOf(mode),
				number(page, 0), number(size, 5));
	}

	private static int number(String value, int fallback) {
		if (value == null) {
			return fallback;
		}
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
	}

	/** 순위표 (F10b-2). 누구나 볼 수 있다. limit은 1~50이고 없으면 50이다. */
	@GetMapping(value = "/leaderboard", params = "!view")
	public List<LeaderboardEntry> leaderboard(@RequestParam(name = "mode", required = false) String mode,
			@RequestParam(name = "limit", required = false) String limit) {
		return statsService.leaderboard(modeOf(mode), limitOf(limit));
	}

	@GetMapping(value = "/leaderboard", params = "view=hall")
	public ResponseEntity<HallResponse> hall(@AuthenticationPrincipal Principal viewer,
			@RequestParam(required = false) String mode, @RequestParam(defaultValue = "MONTH") String period,
			@RequestParam(required = false) String month) {
		requireSolo(mode);
		Long id = viewer != null && viewer.type() == PrincipalType.USER ? Long.valueOf(viewer.id()) : null;
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(solo.hall(id, period, month));
	}

	@GetMapping(value = "/leaderboard", params = "view=result")
	public ResponseEntity<SoloRanks> result(@RequestParam(required = false) String mode,
			@RequestParam(required = false) String gameId) {
		Principal viewer = currentPrincipalProvider.current();
		if (viewer.type() != PrincipalType.USER) {
			throw new ApiException(ErrorCode.LOGIN_REQUIRED);
		}
		requireSolo(mode);
		UUID id;
		try {
			id = UUID.fromString(gameId == null ? "" : gameId);
		} catch (IllegalArgumentException e) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
		return solo.result(Long.parseLong(viewer.id()), id)
				.map(result -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result))
				.orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
	}

	private static void requireSolo(String mode) {
		if (modeOf(mode) != GameMode.SINGLE) {
			throw new ApiException(ErrorCode.INVALID_REQUEST);
		}
	}

	private static GameMode modeOf(String mode) {
		for (GameMode candidate : GameMode.values()) {
			if (candidate.name().equals(mode)) {
				return candidate;
			}
		}
		throw new ApiException(ErrorCode.INVALID_REQUEST, "mode는 SINGLE 또는 MULTI여야 합니다.");
	}

	private static int limitOf(String limit) {
		if (limit == null) {
			return LEADERBOARD_MAX_LIMIT;
		}
		try {
			int parsed = Integer.parseInt(limit);
			if (parsed >= 1 && parsed <= LEADERBOARD_MAX_LIMIT) {
				return parsed;
			}
		} catch (NumberFormatException e) {
			// 아래에서 같은 오류로 거절한다.
		}
		throw new ApiException(ErrorCode.INVALID_REQUEST, "limit은 1~" + LEADERBOARD_MAX_LIMIT + " 사이의 숫자여야 합니다.");
	}
}
