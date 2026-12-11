package com.if1997.market.dto;

import com.if1997.market.Company;
import com.if1997.market.DebtLevel;
import com.if1997.market.ExportLevel;
import com.if1997.market.Sector;

/** basePrice, volatility는 PRD GET /companies 응답에 포함하지 않는다. */
public record CompanyResponse(String code, String name, Sector sector, DebtLevel debtLevel, ExportLevel exportLevel) {

	public static CompanyResponse from(Company company) {
		return new CompanyResponse(
				company.code(), company.name(), company.sector(), company.debtLevel(), company.exportLevel());
	}
}
