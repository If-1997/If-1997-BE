package com.if1997.ranking.dto;

import java.util.List;

import com.if1997.ranking.Ranking;

/** RANKING_UPDATED { turn, rankings: [{ seat, nickname, asset, rank }] }. */
public record RankingUpdatedPayload(int turn, List<RankingEntry> rankings) {

	public static RankingUpdatedPayload from(Ranking ranking) {
		return new RankingUpdatedPayload(ranking.turn(),
				ranking.seats().stream().map(RankingEntry::from).toList());
	}
}
