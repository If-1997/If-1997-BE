package com.if1997.domain.market.dto.response;

import com.if1997.domain.market.model.Company;
import com.if1997.domain.market.model.DebtLevel;
import com.if1997.domain.market.model.ExportLevel;
import com.if1997.domain.market.model.Sector;

/** basePrice, volatility는 PRD GET /companies 응답에 포함하지 않는다. */
public record CompanyResponse(String code, String name, Sector sector, DebtLevel debtLevel, ExportLevel exportLevel) {

	public static CompanyResponse from(Company company) {
		return new CompanyResponse(
				company.code(), company.name(), company.sector(), company.debtLevel(), company.exportLevel());
	}
}
