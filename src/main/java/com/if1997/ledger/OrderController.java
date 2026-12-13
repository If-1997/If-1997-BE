package com.if1997.ledger;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.common.error.ApiException;
import com.if1997.common.error.ErrorCode;
import com.if1997.contract.CurrentPrincipalProvider;
import com.if1997.ledger.dto.OrderResponse;
import com.if1997.ledger.dto.PlaceOrderRequest;
import com.if1997.ledger.dto.PortfolioResponse;

/**
 * 주문·포트폴리오 (모듈 8, F8-1~F8-5). {@link LedgerPhaseListener}가 {@code !fake} 프로파일에만 있어
 * 같은 프로파일로 묶는다 — 다른 모듈을 혼자 개발할 때 쓰는 기본(fake) 프로파일에서는 이 REST 엔드포인트도
 * 같이 빠진다({@code LedgerView}만 {@link com.if1997.contract.fake.EmptyLedgerView}로 대체되면 충분하다).
 */
@RestController
@Profile("!fake")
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
	public OrderResponse placeOrder(@PathVariable("gameId") String gameId, @RequestBody PlaceOrderRequest request) {
		validate(request);
		return ledgerPhaseListener.placeOrder(currentPrincipalProvider.current(), gameId, request.clientOrderId(),
				request.companyCode(), request.side(), request.quantity());
	}

	@GetMapping("/portfolio")
	public PortfolioResponse portfolio(@PathVariable("gameId") String gameId) {
		return ledgerPhaseListener.viewPortfolio(currentPrincipalProvider.current(), gameId);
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
