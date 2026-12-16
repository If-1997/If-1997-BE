package com.if1997.domain.market.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import com.if1997.contract.market.CompanyCatalog;
import com.if1997.domain.market.model.Company;

/** 서버 시작 시 data/companies.json을 한 번 읽어 메모리에 둔다. 항상 6개가 있어야 하며, 아니면 서버가 뜨지 않는다. */
@Service
public class CompanyService implements CompanyCatalog {

	static final String DEFAULT_RESOURCE_PATH = "data/companies.json";
	static final int EXPECTED_COMPANY_COUNT = 6;

	private final List<Company> companies;
	private final List<String> companyCodes;

	public CompanyService(ObjectMapper objectMapper) {
		this.companies = load(objectMapper, DEFAULT_RESOURCE_PATH);
		this.companyCodes = companies.stream().map(Company::code).toList();
	}

	public List<Company> findAll() {
		return companies;
	}

	@Override
	public List<String> companyCodes() {
		return companyCodes;
	}

	/** 테스트에서 다른 리소스 경로(없는 파일, 깨진 파일 등)로 fail-fast 동작을 직접 확인하기 위한 통로. */
	static List<Company> load(ObjectMapper objectMapper, String resourcePath) {
		ClassPathResource resource = new ClassPathResource(resourcePath);
		if (!resource.exists()) {
			throw new IllegalStateException("회사 고정 데이터 파일을 찾을 수 없습니다: " + resourcePath);
		}

		List<Company> loaded;
		try (InputStream in = resource.getInputStream()) {
			loaded = objectMapper.readValue(in, new TypeReference<List<Company>>() {});
		} catch (IOException | JacksonException e) {
			throw new IllegalStateException("회사 고정 데이터 파일을 읽지 못했습니다: " + resourcePath, e);
		}

		if (loaded.size() != EXPECTED_COMPANY_COUNT) {
			throw new IllegalStateException(
					"회사는 정확히 " + EXPECTED_COMPANY_COUNT + "개여야 하는데 " + loaded.size() + "개입니다: " + resourcePath);
		}
		requireUnique(loaded, Company::code, "code", resourcePath);
		requireUnique(loaded, Company::sector, "sector", resourcePath);
		return List.copyOf(loaded);
	}

	private static <T> void requireUnique(
			List<Company> companies, Function<Company, T> field, String fieldName, String resourcePath) {
		Set<T> seen = new HashSet<>();
		for (Company company : companies) {
			if (!seen.add(field.apply(company))) {
				throw new IllegalStateException(
						"회사 " + fieldName + "가 중복되었습니다: " + field.apply(company) + " (" + resourcePath + ")");
			}
		}
	}
}
