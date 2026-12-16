package com.if1997.domain.market.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import com.if1997.domain.market.service.CompanyService;
import com.if1997.global.exception.GlobalExceptionHandler;

class CompanyControllerTest {

	private static final Set<String> EXPECTED_FIELDS =
			Set.of("code", "name", "sector", "debtLevel", "exportLevel");

	private final ObjectMapper objectMapper = new ObjectMapper();
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		CompanyService companyService = new CompanyService(objectMapper);
		CompanyController controller = new CompanyController(companyService);
		mockMvc = MockMvcBuilders.standaloneSetup(controller)
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private ResultActions getCompanies() throws Exception {
		return mockMvc.perform(get("/api/companies"));
	}

	@Test
	void 회사_6개를_code_name_sector_debtLevel_exportLevel만_담아_돌려준다() throws Exception {
		getCompanies()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(6))
				.andExpect(jsonPath("$[0].code").isNotEmpty())
				.andExpect(jsonPath("$[0].name").isNotEmpty())
				.andExpect(jsonPath("$[0].sector").isNotEmpty())
				.andExpect(jsonPath("$[0].debtLevel").isNotEmpty())
				.andExpect(jsonPath("$[0].exportLevel").isNotEmpty());
	}

	@Test
	void basePrice와_volatility는_응답에_없다() throws Exception {
		getCompanies()
				.andExpect(jsonPath("$[0].basePrice").doesNotExist())
				.andExpect(jsonPath("$[0].volatility").doesNotExist());
	}

	@Test
	void 응답의_모든_회사가_정확히_5개_필드만_가진다() throws Exception {
		String body = getCompanies().andReturn().getResponse().getContentAsString();

		List<Map<String, Object>> companies = objectMapper.readValue(body, new TypeReference<>() {});

		assertThat(companies).allSatisfy(company -> assertThat(company.keySet()).isEqualTo(EXPECTED_FIELDS));
	}

	@Test
	void 회사_코드는_모두_서로_다르다() throws Exception {
		String body = getCompanies().andReturn().getResponse().getContentAsString();

		List<Map<String, Object>> companies = objectMapper.readValue(body, new TypeReference<>() {});
		Set<Object> codes = companies.stream().map(company -> company.get("code")).collect(Collectors.toSet());

		assertThat(codes).hasSize(companies.size());
	}
}
