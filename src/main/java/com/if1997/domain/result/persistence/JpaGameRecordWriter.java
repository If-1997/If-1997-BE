package com.if1997.domain.result.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.if1997.contract.model.GameMode;
import com.if1997.contract.model.GameResult;
import com.if1997.contract.model.PlayerResult;
import com.if1997.contract.model.Principal;
import com.if1997.contract.model.PrincipalType;
import com.if1997.contract.model.Scenario;
import com.if1997.contract.model.Trade;
import com.if1997.domain.result.entity.GameEntity;
import com.if1997.domain.result.entity.GamePlayerEntity;
import com.if1997.domain.result.entity.GameStatus;
import com.if1997.domain.result.entity.TradeEntity;

@Service
class JpaGameRecordWriter implements GameRecordWriter {

	private final GameRepository gameRepository;
	private final GamePlayerRepository gamePlayerRepository;
	private final TradeRepository tradeRepository;

	JpaGameRecordWriter(GameRepository gameRepository, GamePlayerRepository gamePlayerRepository,
			TradeRepository tradeRepository) {
		this.gameRepository = gameRepository;
		this.gamePlayerRepository = gamePlayerRepository;
		this.tradeRepository = tradeRepository;
	}

	@Override
	@Transactional
	public void saveFinished(GameResult result, long seed, List<Trade> trades, Instant startedAt,
			Instant finishedAt) {
		UUID gameId = UUID.fromString(result.gameId());
		Scenario scenario = result.reveal().scenario();
		gameRepository.save(new GameEntity(gameId, result.mode(), seed, scenario.crisis(), scenario.recovery(),
				scenario.boomSector(), GameStatus.FINISHED, startedAt, finishedAt));
		gamePlayerRepository.saveAll(result.players().stream()
				.map(player -> toPlayerEntity(gameId, result.mode(), player))
				.collect(Collectors.toList()));
		tradeRepository.saveAll(trades.stream()
				.map(trade -> toTradeEntity(gameId, trade))
				.collect(Collectors.toList()));
	}

	@Override
	@Transactional
	public void saveAbortedMulti(String gameId, GameMode mode, Instant startedAt, Instant finishedAt) {
		gameRepository.save(new GameEntity(UUID.fromString(gameId), mode, null, null, null, null,
				GameStatus.ABORTED, startedAt, finishedAt));
	}

	private GamePlayerEntity toPlayerEntity(UUID gameId, GameMode mode, PlayerResult player) {
		Principal principal = player.principal();
		Long userId = principal.type() == PrincipalType.USER ? Long.valueOf(principal.id()) : null;
		UUID guestId = principal.type() == PrincipalType.GUEST ? UUID.fromString(principal.id()) : null;
		return new GamePlayerEntity(gameId, player.seat(), userId, guestId, player.nickname(), mode,
				player.finalCash(), player.finalAsset(), player.rank(), player.outcome(), player.finishedConnected());
	}

	private TradeEntity toTradeEntity(UUID gameId, Trade trade) {
		return new TradeEntity(gameId, trade.seat(), trade.turn(), trade.week(), trade.companyCode(), trade.side(),
				trade.quantity(), trade.price(), trade.fee(), trade.emergency(), trade.createdAt());
	}

	@Override
	public boolean alreadySaved(String gameId) {
		return gameRepository.existsById(UUID.fromString(gameId));
	}
}
