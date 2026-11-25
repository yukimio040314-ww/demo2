package com.example.mall.service;

import com.example.mall.vo.NlSearchResponse.Resolved;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 自然语言解析的规则层验收（对应 EXTENSION_DESIGN_V2 3.1 验收项 1、3）。
 * 不依赖数据库与模型：直接注入词典快照，模型关闭。
 */
class NlQueryParserTest {

    private static final NlCatalog CATALOG = new NlCatalog(
            Map.ofEntries(
                    Map.entry("数码产品", 1L), Map.entry("耳机", 1L), Map.entry("降噪", 1L),
                    Map.entry("手写板", 1L), Map.entry("相机", 1L), Map.entry("小家电", 2L),
                    Map.entry("家居用品", 2L), Map.entry("灯具", 2L), Map.entry("台灯", 2L),
                    Map.entry("氛围灯", 2L), Map.entry("夜灯", 2L), Map.entry("咖啡机", 2L),
                    Map.entry("服装鞋包", 3L), Map.entry("背包", 3L), Map.entry("双肩包", 3L),
                    Map.entry("针织", 3L), Map.entry("包", 3L)),
            Map.of(1L, "数码产品", 2L, "家居用品", 3L, "服装鞋包"),
            Set.of(1L, 2L, 3L),
            Set.of("LUMA", "QUIET AIR", "ORBIT"));

    private final NlQueryParser parser = new NlQueryParser(null, null, false, "", "", "", 800);

    private Resolved parse(String input) {
        NlQueryParser.Outcome outcome = parser.parse(input, CATALOG);
        assertNotNull(outcome);
        return outcome.resolved();
    }

    @Test
    void parsesTwentyRepresentativeSentences() {
        assertCase("500以内的降噪耳机，销量高的", 1L, null, "500", "sales", "降噪");
        assertCase("千元以内的咖啡机", 2L, null, "1000", null, null);
        assertCase("300到800的背包", 3L, "300", "800", null, null);
        assertCase("便宜的灯具", 2L, null, null, "price_asc", null);
        assertCase("1500以内的手写板", 1L, null, "1500", null, null);
        assertCase("价格从低到高的耳机", 1L, null, null, "price_asc", null);
        assertCase("帮我找一款适合通勤的双肩包", 3L, null, null, null, "通勤");
        assertCase("500以下的家居用品", 2L, null, "500", null, null);
        assertCase("销量最高的数码产品", 1L, null, null, "sales", null);
        assertCase("2000以上的相机", 1L, "2000", null, null, null);
        assertCase("百元内的小夜灯", 2L, null, "100", null, null);
        assertCase("颜值高的针织衫", 3L, null, null, null, null);
        assertCase("不超过300的台灯", 2L, null, "300", null, null);
        assertCase("LUMA 氛围灯", 2L, null, null, null, null);
        assertCase("最新上架的数码产品", 1L, null, null, "default", null);
        assertCase("预算 800 元 买个小家电", 2L, null, "800", null, null);
        assertCase("降噪耳机 500-1000 元", 1L, "500", "1000", null, "降噪");
        assertCase("一千五以内的手写板", 1L, null, "1500", null, null);
        assertCase("500以内的降噪耳机 要销量高 还要便宜", 1L, null, "500", "sales", "降噪");
        assertCase("100 元以上 300 元以下的台灯", 2L, "100", "300", null, null);
    }

    private void assertCase(String input, Long categoryId, String min, String max, String sort, String keywordPart) {
        Resolved resolved = parse(input);
        String message = "输入：" + input + " → " + resolved;
        if (categoryId == null) {
            assertNull(resolved.categoryId(), message);
        } else {
            assertEquals(categoryId, resolved.categoryId(), message);
        }
        assertEquals(min == null ? null : new BigDecimal(min), resolved.minPrice(), message);
        assertEquals(max == null ? null : new BigDecimal(max), resolved.maxPrice(), message);
        assertEquals(sort, resolved.sort(), message);
        if (keywordPart != null) {
            assertNotNull(resolved.keyword(), message);
            assertTrue(resolved.keyword().contains(keywordPart), message + "，关键词应包含 " + keywordPart);
        }
    }

    @Test
    void keepsSpecificCategoryWordButDropsQuestionWords() {
        // "台灯"同时是类目别名与具体商品词：留作关键词，否则只按"家居用品"检索
        Resolved resolved = parse("500 元以内的台灯怎么选");
        assertEquals(2L, resolved.categoryId());
        assertEquals("台灯", resolved.keyword());
        // 宽泛类目名不进关键词，避免把检索收得过窄
        assertNull(parse("500以下的家居用品").keyword());
    }

    @Test
    void brandIsRecognisedCaseInsensitively() {
        assertEquals("LUMA", parse("luma 氛围灯").brand());
        assertEquals("QUIET AIR", parse("quiet air 耳机").brand());
    }

    @Test
    void illegalInputDegradesToKeywordInsteadOfThrowing() {
        // 注入式输入：不能产生条件，只能退化为关键词
        NlQueryParser.Outcome injection = parser.parse("1=1; drop table product--", CATALOG);
        assertEquals("FALLBACK", injection.source());
        assertNotNull(injection.resolved().keyword());
        assertNull(injection.resolved().categoryId());
        assertNull(injection.resolved().sort());

        // 超长输入：截断到 200 字符，不抛异常
        String longText = "耳机".repeat(300);
        Resolved truncated = parse(longText);
        assertNotNull(truncated);

        // emoji 混排：不抛出、不产生非法条件
        Resolved emoji = parse("😀😀 好想要个耳机 🎧 500以内");
        assertEquals(1L, emoji.categoryId());
        assertEquals(new BigDecimal("500"), emoji.maxPrice());
    }

    @Test
    void priceEdgeCasesAreSanitised() {
        // 下限大于上限：丢弃下限，保留上限
        Resolved reversed = parse("800 到 300 的耳机");
        assertEquals(new BigDecimal("300"), reversed.minPrice());
        assertEquals(new BigDecimal("800"), reversed.maxPrice());

        // 超出允许上限的价格条件被丢弃，其余条件仍然生效
        NlQueryParser.Outcome tooLarge = parser.parse("999999以上的耳机", CATALOG);
        assertNull(tooLarge.resolved().minPrice());
        assertEquals(1L, tooLarge.resolved().categoryId());
    }

    @Test
    void chineseNumbersAreConverted() {
        assertEquals(500, NlQueryParser.chineseToInt("五百"));
        assertEquals(1500, NlQueryParser.chineseToInt("一千五百"));
        assertEquals(1500, NlQueryParser.chineseToInt("一千五"));
        assertEquals(350, NlQueryParser.chineseToInt("三百五"));
        assertEquals(12, NlQueryParser.chineseToInt("十二"));
        assertEquals(-1, NlQueryParser.chineseToInt("耳机"));
        assertEquals("500以内", NlQueryParser.normalizeChineseNumbers("五百以内"));
        assertEquals("1500以内", NlQueryParser.normalizeChineseNumbers("一千五以内"));
    }

    @Test
    void normalizationStripsControlCharactersAndFullWidthDigits() {
        assertEquals("500以内", NlQueryParser.normalize("５００以内"));
        assertEquals("ABC 耳机", NlQueryParser.normalize("ＡＢＣ\u0000 耳机"));
        assertEquals("", NlQueryParser.normalize(null));
    }

    @Test
    void catalogSnapshotFallsBackWhenDictionaryUnavailable() {
        NlCatalog empty = NlCatalog.empty();
        NlQueryParser.Outcome outcome = parser.parse("500以内的耳机", empty);
        // 没有类目词典时至少价格能识别，类目为空但不报错
        assertEquals(new BigDecimal("500"), outcome.resolved().maxPrice());
        assertNull(outcome.resolved().categoryId());
        assertEquals(List.of(), outcome.dropped());
    }
}
