package com.if1997.domain.market.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.if1997.domain.market.model.Company;
import com.if1997.domain.market.model.Sector;

class CompanyServiceTest {

	private final ObjectMapper objectMapper = new ObjectMapper();

	private CompanyService defaultService() {
		return new CompanyService(objectMapper);
	}

	@Test
	void 정확히_6개_회사를_불러온다() {
		List<Company> companies = defaultService().findAll();

		assertThat(companies).hasSize(6);
	}

	@Test
	void 업종_6개가_서로_다르다() {
		List<Company> companies = defaultService().findAll();

		Set<Sector> sectors = companies.stream().map(Company::sector).collect(Collectors.toSet());

		assertThat(sectors).hasSize(6);
	}

	@Test
	void 회사_코드가_모두_비어있지_않고_서로_다르다() {
		List<Company> companies = defaultService().findAll();

		Set<String> codes = companies.stream().map(Company::code).collect(Collectors.toSet());

		assertThat(codes).hasSize(companies.size());
		assertThat(codes).allSatisfy(code -> assertThat(code).isNotBlank());
	}

	@Test
	void basePrice와_volatility도_함께_불러온다() {
		List<Company> companies = defaultService().findAll();

		assertThat(companies).allSatisfy(company -> {
			assertThat(company.basePrice()).isPositive();
			assertThat(company.volatility()).isNotNull();
		});
	}

	@Test
	void 리소스_파일이_없으면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "does-not-exist.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void JSON이_깨져_있으면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-malformed.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 회사가_6개가_아니면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-wrong-count.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 회사_코드가_중복되면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-duplicate-code.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 업종이_중복되면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-duplicate-sector.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void code가_빈_문자열이면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-blank-code.json"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void name이_빈_문자열이면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> CompanyService.load(objectMapper, "companies-blank-name.json"))
				.isInstanceOf(IllegalStateException.class);
	}
}
