package com.if1997.domain.ledger.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.contract.auth.CurrentPrincipalProvider;
import com.if1997.domain.ledger.dto.request.EmergencySellRequest;
import com.if1997.domain.ledger.dto.request.PlaceOrderRequest;
import com.if1997.domain.ledger.dto.response.OrderResponse;
import com.if1997.domain.ledger.dto.response.PortfolioResponse;
import com.if1997.domain.ledger.service.LedgerPhaseListener;
import com.if1997.global.exception.ApiException;
import com.if1997.global.exception.ErrorCode;
import com.if1997.global.web.GameActivityRequest;

/**
 * 주문·포트폴리오 (모듈 8, F8-1~F8-5). {@link LedgerPhaseListener}와 함께 항상 켜진다.
 */
@RestController
@RequestMapping("/api/games/{gameId}")
public class OrderController {

	/** clientOrderId를 게임이 끝날 때까지 메모리에 두므로 길이를 제한한다. UUID(36자)가 넉넉히 들어간다. */
	static final int MAX_CLIENT_ORDER_ID_LENGTH = 64;

	private final LedgerPhaseListener ledgerPhaseListener;
	private final CurrentPrincipalProvider currentPrincipalProvider;

	public OrderController(LedgerPhaseListener ledgerPhaseListener, CurrentPrincipalProvider currentPrincipalProvider) {
		this.ledgerPhaseListener = ledgerPhaseListener;
		this.currentPrincipalProvider = currentPrincipalProvider;
	}

	@PostMapping("/orders")
	public OrderResponse placeOrder(@PathVariable("gameId") String gameId,
			@RequestBody PlaceOrderRequest request, HttpServletRequest http) {
		validate(request);
		var execution = ledgerPhaseListener.placeOrder(currentPrincipalProvider.current(), gameId, request.clientOrderId(),
				request.companyCode(), request.side(), request.quantity());
		return orderResponse(execution, http);
	}

	@PostMapping("/emergency-sell")
	public OrderResponse emergencySell(@PathVariable("gameId") String gameId,
			@RequestBody EmergencySellRequest request, HttpServletRequest http) {
		validate(request);
		var execution = ledgerPhaseListener.emergencySell(currentPrincipalProvider.current(), gameId, request.clientOrderId(),
				request.companyCode());
		return orderResponse(execution, http);
	}

	private OrderResponse orderResponse(LedgerPhaseListener.OrderExecution execution, HttpServletRequest http) {
		if (execution.replayed()) {
			GameActivityRequest.markUnchanged(http);
		}
		return execution.response();
	}

	@GetMapping("/portfolio")
	public PortfolioResponse portfolio(@PathVariable("gameId") String gameId) {
		return ledgerPhaseListener.viewPortfolio(currentPrincipalProvider.current(), gameId);
	}

	private void validate(EmergencySellRequest request) {
		if (request.clientOrderId() == null || request.clientOrderId().isBlank()
				|| request.clientOrderId().length() > MAX_CLIENT_ORDER_ID_LENGTH) {
			throw new ApiException(ErrorCode.INVALID_REQUEST,
					"clientOrderId는 1~" + MAX_CLIENT_ORDER_ID_LENGTH + "자여야 합니다.");
		}
		if (request.companyCode() == null || request.companyCode().isBlank()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "companyCode가 필요합니다.");
		}
	}

	private void validate(PlaceOrderRequest request) {
		if (request.clientOrderId() == null || request.clientOrderId().isBlank()
				|| request.clientOrderId().length() > MAX_CLIENT_ORDER_ID_LENGTH) {
			throw new ApiException(ErrorCode.INVALID_REQUEST,
					"clientOrderId는 1~" + MAX_CLIENT_ORDER_ID_LENGTH + "자여야 합니다.");
		}
		if (request.companyCode() == null || request.companyCode().isBlank()) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "companyCode가 필요합니다.");
		}
		if (request.side() == null) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "side가 필요합니다.");
		}
		if (request.quantity() == null || request.quantity() <= 0 || request.quantity() > Integer.MAX_VALUE) {
			throw new ApiException(ErrorCode.INVALID_REQUEST, "quantity는 1~" + Integer.MAX_VALUE + " 사이여야 합니다.");
		}
	}
}
