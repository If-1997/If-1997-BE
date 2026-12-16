package com.if1997.domain.content;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import com.if1997.contract.market.CompanyCatalog;
import com.if1997.contract.market.MarketContent;
import com.if1997.contract.model.BoomSector;
import com.if1997.contract.model.Direction;
import com.if1997.contract.model.NewsTarget;

/**
 * 서버 시작 시 뉴스·소문 문구 템플릿을 JSON에서 읽어 메모리에 둔다 (F7-1~F7-3).
 * target×targetId×direction×strength(뉴스), companyCode×direction(소문) 조합마다 문구가
 * 최소 {@link #MIN_PHRASES_PER_COMBO}개 없으면 서버가 뜨지 않는다. 회사 코드는
 * {@link CompanyCatalog}(시장 모듈이 읽은 data/companies.json)가 유일한 출처다 — 여기서 다시 하드코딩하지 않는다.
 */
@Service
public class ContentService implements MarketContent {

	static final String NEWS_RESOURCE_PATH = "data/news-templates.json";
	static final String RUMOR_RESOURCE_PATH = "data/rumor-templates.json";
	static final int MIN_PHRASES_PER_COMBO = 3;

	private final List<NewsTemplate> newsTemplates;
	private final List<RumorTemplate> rumorTemplates;

	public ContentService(ObjectMapper objectMapper, CompanyCatalog companyCatalog) {
		List<String> companyCodes = companyCatalog.companyCodes();
		this.newsTemplates = loadNews(objectMapper, NEWS_RESOURCE_PATH, companyCodes, MIN_PHRASES_PER_COMBO);
		this.rumorTemplates = loadRumors(objectMapper, RUMOR_RESOURCE_PATH, companyCodes, MIN_PHRASES_PER_COMBO);
	}

	@Override
	public List<MarketContent.News> findNewsTemplates(NewsTarget target, String targetId, Direction direction, int strength) {
		return filterNews(newsTemplates, target, targetId, direction, strength).stream()
				.map(t -> new MarketContent.News(t.id(), t.headline(), t.body())).toList();
	}

	@Override
	public List<MarketContent.Rumor> findRumorTemplates(String companyCode, Direction direction) {
		return filterRumors(rumorTemplates, companyCode, direction).stream()
				.map(t -> new MarketContent.Rumor(t.text())).toList();
	}

	static List<NewsTemplate> filterNews(
			List<NewsTemplate> templates, NewsTarget target, String targetId, Direction direction, int strength) {
		return templates.stream()
				.filter(t -> t.target() == target)
				.filter(t -> Objects.equals(t.targetId(), targetId))
				.filter(t -> t.direction() == direction)
				.filter(t -> t.strength() == strength)
				.toList();
	}

	static List<RumorTemplate> filterRumors(List<RumorTemplate> templates, String companyCode, Direction direction) {
		return templates.stream()
				.filter(t -> t.companyCode().equals(companyCode))
				.filter(t -> t.direction() == direction)
				.toList();
	}

	/** 테스트에서 다른 리소스 경로·회사 목록·최소 개수로 fail-fast 동작을 직접 확인하기 위한 통로. */
	static List<NewsTemplate> loadNews(
			ObjectMapper objectMapper, String resourcePath, List<String> companyCodes, int minPhrasesPerCombo) {
		List<NewsTemplate> loaded =
				readList(objectMapper, resourcePath, new TypeReference<List<NewsTemplate>>() {}, "뉴스");
		requireUniqueIds(loaded.stream().map(NewsTemplate::id).toList(), resourcePath, "뉴스");

		Set<String> companyCodeSet = Set.copyOf(companyCodes);
		Set<String> sectorNames = new HashSet<>();
		for (BoomSector sector : BoomSector.values()) {
			sectorNames.add(sector.name());
		}
		for (NewsTemplate t : loaded) {
			if (t.target() == NewsTarget.COMPANY && !companyCodeSet.contains(t.targetId())) {
				throw new IllegalStateException("뉴스 템플릿 " + t.id() + "의 targetId가 알 수 없는 회사 코드입니다: "
						+ t.targetId() + " (" + resourcePath + ")");
			}
			if (t.target() == NewsTarget.SECTOR && !sectorNames.contains(t.targetId())) {
				throw new IllegalStateException(
						"뉴스 템플릿 " + t.id() + "의 targetId가 알 수 없는 업종입니다: " + t.targetId() + " (" + resourcePath + ")");
			}
		}

		List<String> deficient = findDeficientNewsCombos(loaded, companyCodes, minPhrasesPerCombo);
		if (!deficient.isEmpty()) {
			throw new IllegalStateException(
					"뉴스 문구가 부족한 조합이 있습니다 (" + resourcePath + "): " + String.join(", ", deficient));
		}
		return List.copyOf(loaded);
	}

	static List<RumorTemplate> loadRumors(
			ObjectMapper objectMapper, String resourcePath, List<String> companyCodes, int minPhrasesPerCombo) {
		List<RumorTemplate> loaded =
				readList(objectMapper, resourcePath, new TypeReference<List<RumorTemplate>>() {}, "소문");
		requireUniqueIds(loaded.stream().map(RumorTemplate::id).toList(), resourcePath, "소문");

		Set<String> companyCodeSet = Set.copyOf(companyCodes);
		for (RumorTemplate t : loaded) {
			if (!companyCodeSet.contains(t.companyCode())) {
				throw new IllegalStateException("소문 템플릿 " + t.id() + "의 companyCode가 알 수 없는 회사 코드입니다: "
						+ t.companyCode() + " (" + resourcePath + ")");
			}
		}

		List<String> deficient = findDeficientRumorCombos(loaded, companyCodes, minPhrasesPerCombo);
		if (!deficient.isEmpty()) {
			throw new IllegalStateException(
					"소문 문구가 부족한 조합이 있습니다 (" + resourcePath + "): " + String.join(", ", deficient));
		}
		return List.copyOf(loaded);
	}

	private static <T> List<T> readList(
			ObjectMapper objectMapper, String resourcePath, TypeReference<List<T>> typeRef, String kind) {
		ClassPathResource resource = new ClassPathResource(resourcePath);
		if (!resource.exists()) {
			throw new IllegalStateException(kind + " 문구 템플릿 파일을 찾을 수 없습니다: " + resourcePath);
		}
		try (InputStream in = resource.getInputStream()) {
			return objectMapper.readValue(in, typeRef);
		} catch (IOException | JacksonException e) {
			throw new IllegalStateException(kind + " 문구 템플릿 파일을 읽지 못했습니다: " + resourcePath, e);
		}
	}

	private static void requireUniqueIds(List<String> ids, String resourcePath, String kind) {
		Set<String> seen = new HashSet<>();
		for (String id : ids) {
			if (!seen.add(id)) {
				throw new IllegalStateException(kind + " 템플릿 id가 중복되었습니다: " + id + " (" + resourcePath + ")");
			}
		}
	}

	static List<String> findDeficientNewsCombos(List<NewsTemplate> templates, List<String> companyCodes, int minCount) {
		Map<String, Integer> counts = new HashMap<>();
		for (NewsTemplate t : templates) {
			counts.merge(newsComboKey(t.target(), t.targetId(), t.direction(), t.strength()), 1, Integer::sum);
		}
		List<String> deficient = new ArrayList<>();
		for (Direction direction : Direction.values()) {
			for (int strength = 1; strength <= 3; strength++) {
				checkCombo(counts, deficient, newsComboKey(NewsTarget.MARKET, null, direction, strength), minCount);
				for (BoomSector sector : BoomSector.values()) {
					checkCombo(
							counts, deficient, newsComboKey(NewsTarget.SECTOR, sector.name(), direction, strength), minCount);
				}
				for (String code : companyCodes) {
					checkCombo(counts, deficient, newsComboKey(NewsTarget.COMPANY, code, direction, strength), minCount);
				}
			}
		}
		return deficient;
	}

	static List<String> findDeficientRumorCombos(List<RumorTemplate> templates, List<String> companyCodes, int minCount) {
		Map<String, Integer> counts = new HashMap<>();
		for (RumorTemplate t : templates) {
			counts.merge(rumorComboKey(t.companyCode(), t.direction()), 1, Integer::sum);
		}
		List<String> deficient = new ArrayList<>();
		for (String code : companyCodes) {
			for (Direction direction : Direction.values()) {
				checkCombo(counts, deficient, rumorComboKey(code, direction), minCount);
			}
		}
		return deficient;
	}

	private static void checkCombo(Map<String, Integer> counts, List<String> deficient, String key, int minCount) {
		int actual = counts.getOrDefault(key, 0);
		if (actual < minCount) {
			deficient.add(key + " (필요 " + minCount + ", 실제 " + actual + ")");
		}
	}

	private static String newsComboKey(NewsTarget target, String targetId, Direction direction, int strength) {
		return "NEWS/" + target + "/" + (targetId == null ? "-" : targetId) + "/" + direction + "/" + strength;
	}

	private static String rumorComboKey(String companyCode, Direction direction) {
		return "RUMOR/" + companyCode + "/" + direction;
	}
}
