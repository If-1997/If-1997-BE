package com.if1997.domain.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.if1997.contract.model.Direction;
import com.if1997.contract.model.NewsTarget;

class ContentServiceTest {

	private static final List<String> COMPANY_CODES = List.of("NEULBOM", "BYEOLBIT", "TAESAN", "DAON", "ONNURI",
			"PUREUN", "GEUMBYEOL", "HANBYEOL", "SAEBYEOL");

	private final ObjectMapper objectMapper = new ObjectMapper();

	// ----- NewsTemplate/RumorTemplate 생성자 검증 -----

	@Test
	void MARKET_템플릿은_targetId가_null이어도_된다() {
		NewsTemplate template = new NewsTemplate("n1", NewsTarget.MARKET, null, Direction.UP, 1, "h", "b");

		assertThat(template.targetId()).isNull();
	}

	@Test
	void MARKET인데_targetId가_있으면_생성자가_거부한다() {
		assertThatThrownBy(() -> new NewsTemplate("n1", NewsTarget.MARKET, "EXPORT", Direction.UP, 1, "h", "b"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void MARKET이_아닌데_targetId가_없으면_생성자가_거부한다() {
		assertThatThrownBy(() -> new NewsTemplate("n1", NewsTarget.COMPANY, null, Direction.UP, 1, "h", "b"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void strength가_1에서_3_범위를_벗어나면_생성자가_거부한다() {
		assertThatThrownBy(() -> new NewsTemplate("n1", NewsTarget.MARKET, null, Direction.UP, 0, "h", "b"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new NewsTemplate("n1", NewsTarget.MARKET, null, Direction.UP, 4, "h", "b"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void RumorTemplate은_빈_문자열을_거부한다() {
		assertThatThrownBy(() -> new RumorTemplate("", "NEULBOM", Direction.UP, "t"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new RumorTemplate("r1", "NEULBOM", Direction.UP, " "))
				.isInstanceOf(IllegalArgumentException.class);
	}

	// ----- filterNews / filterRumors -----

	@Test
	void filterNews는_target_targetId_direction_strength가_모두_맞는_것만_돌려준다() {
		NewsTemplate match = new NewsTemplate("a", NewsTarget.COMPANY, "NEULBOM", Direction.UP, 2, "h1", "b1");
		NewsTemplate wrongStrength = new NewsTemplate("b", NewsTarget.COMPANY, "NEULBOM", Direction.UP, 1, "h2", "b2");
		NewsTemplate wrongCompany = new NewsTemplate("c", NewsTarget.COMPANY, "TAESAN", Direction.UP, 2, "h3", "b3");
		NewsTemplate wrongDirection = new NewsTemplate("d", NewsTarget.COMPANY, "NEULBOM", Direction.DOWN, 2, "h4", "b4");
		NewsTemplate wrongTarget = new NewsTemplate("e", NewsTarget.MARKET, null, Direction.UP, 2, "h5", "b5");
		List<NewsTemplate> all = List.of(match, wrongStrength, wrongCompany, wrongDirection, wrongTarget);

		List<NewsTemplate> found = ContentService.filterNews(all, NewsTarget.COMPANY, "NEULBOM", Direction.UP, 2);

		assertThat(found).containsExactly(match);
	}

	@Test
	void filterRumors는_companyCode와_direction이_맞는_것만_돌려준다() {
		RumorTemplate match = new RumorTemplate("a", "NEULBOM", Direction.UP, "t1");
		RumorTemplate wrongCompany = new RumorTemplate("b", "TAESAN", Direction.UP, "t2");
		RumorTemplate wrongDirection = new RumorTemplate("c", "NEULBOM", Direction.DOWN, "t3");
		List<RumorTemplate> all = List.of(match, wrongCompany, wrongDirection);

		List<RumorTemplate> found = ContentService.filterRumors(all, "NEULBOM", Direction.UP);

		assertThat(found).containsExactly(match);
	}

	// ----- 조합 커버리지 집계 -----

	@Test
	void findDeficientNewsCombos는_부족한_조합만_모자란_개수와_함께_돌려준다() {
		List<String> twoCompanies = List.of("A", "B");
		List<NewsTemplate> onlyOneCombo = List.of(
				new NewsTemplate("n1", NewsTarget.COMPANY, "A", Direction.UP, 1, "h1", "b1"),
				new NewsTemplate("n2", NewsTarget.COMPANY, "A", Direction.UP, 1, "h2", "b2"));

		List<String> deficient = ContentService.findDeficientNewsCombos(onlyOneCombo, twoCompanies, 2);

		assertThat(deficient).isNotEmpty();
		assertThat(deficient).noneMatch(line -> line.startsWith("NEWS/COMPANY/A/UP/1 "));
		assertThat(deficient).anyMatch(line -> line.startsWith("NEWS/COMPANY/B/UP/1 "));
	}

	@Test
	void findDeficientRumorCombos는_부족한_조합만_모자란_개수와_함께_돌려준다() {
		List<String> twoCompanies = List.of("A", "B");
		List<RumorTemplate> onlyOneCombo = List.of(
				new RumorTemplate("r1", "A", Direction.UP, "t1"),
				new RumorTemplate("r2", "A", Direction.UP, "t2"));

		List<String> deficient = ContentService.findDeficientRumorCombos(onlyOneCombo, twoCompanies, 2);

		assertThat(deficient).noneMatch(line -> line.startsWith("RUMOR/A/UP "));
		assertThat(deficient).anyMatch(line -> line.startsWith("RUMOR/A/DOWN "));
		assertThat(deficient).anyMatch(line -> line.startsWith("RUMOR/B/UP "));
	}

	// ----- 실제 운영 데이터 (data/news-templates.json / data/rumor-templates.json) -----

	@Test
	void 실제_뉴스_문구_파일은_78개_조합_모두_충분하다() {
		List<NewsTemplate> templates = ContentService.loadNews(objectMapper, "data/news-templates.json", COMPANY_CODES, 3);

		assertThat(templates).hasSizeGreaterThanOrEqualTo(234);
		assertThat(ContentService.findDeficientNewsCombos(templates, COMPANY_CODES, 3)).isEmpty();
	}

	@Test
	void 실제_소문_문구_파일은_18개_조합_모두_충분하다() {
		List<RumorTemplate> templates = ContentService.loadRumors(objectMapper, "data/rumor-templates.json", COMPANY_CODES, 3);

		assertThat(templates).hasSizeGreaterThanOrEqualTo(54);
		assertThat(ContentService.findDeficientRumorCombos(templates, COMPANY_CODES, 3)).isEmpty();
	}

	// ----- fail-fast: 뉴스 -----

	@Test
	void 뉴스_리소스_파일이_없으면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> ContentService.loadNews(objectMapper, "does-not-exist.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 뉴스_JSON이_깨져_있으면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> ContentService.loadNews(objectMapper, "news-templates-malformed.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 뉴스_템플릿_id가_중복되면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadNews(objectMapper, "news-templates-duplicate-id.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void COMPANY_targetId가_알_수_없는_회사코드면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadNews(objectMapper, "news-templates-unknown-company.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void SECTOR_targetId가_알_수_없는_업종이면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadNews(objectMapper, "news-templates-unknown-sector.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 뉴스_조합별_문구가_최소개수_미달이면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadNews(objectMapper, "news-templates-missing-combo.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	// ----- fail-fast: 소문 -----

	@Test
	void 소문_리소스_파일이_없으면_서버가_뜨지_않는다() {
		assertThatThrownBy(() -> ContentService.loadRumors(objectMapper, "does-not-exist.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 소문_JSON이_깨져_있으면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadRumors(objectMapper, "rumor-templates-malformed.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 소문_템플릿_id가_중복되면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadRumors(objectMapper, "rumor-templates-duplicate-id.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 소문_companyCode가_알_수_없는_회사코드면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadRumors(objectMapper, "rumor-templates-unknown-company.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void 소문_조합별_문구가_최소개수_미달이면_서버가_뜨지_않는다() {
		assertThatThrownBy(
				() -> ContentService.loadRumors(objectMapper, "rumor-templates-missing-combo.json", COMPANY_CODES, 3))
				.isInstanceOf(IllegalStateException.class);
	}
}
