package com.if1997.domain.stats.dto.response;

public record SoloRanks(String month, Standing monthly, Standing yearly, Standing allTime,
		long monthlyRise, boolean personalBest) {

	public record Standing(long rank, long participants) {
	}
}
