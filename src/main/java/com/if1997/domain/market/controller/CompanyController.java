package com.if1997.domain.market.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.if1997.domain.market.dto.response.CompanyResponse;
import com.if1997.domain.market.service.CompanyService;

@RestController
@RequestMapping("/api/companies")
public class CompanyController {

	private final CompanyService companyService;

	public CompanyController(CompanyService companyService) {
		this.companyService = companyService;
	}

	@GetMapping
	public List<CompanyResponse> getCompanies() {
		return companyService.findAll().stream().map(CompanyResponse::from).toList();
	}
}
