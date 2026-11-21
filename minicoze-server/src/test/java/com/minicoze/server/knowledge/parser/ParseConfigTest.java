package com.minicoze.server.knowledge.parser;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 解析配置的读写形态。
 *
 * 钉的是「读库路径宽容」：库里存的值都是写入时校验过的，但历史行可能缺字段或格式变了，
 * 解析失败必须回退而不是抛异常 —— 一行脏数据不该把整个索引任务带崩。
 */
@DisplayName("解析配置")
class ParseConfigTest {

    @Test
    @DisplayName("读库：缺字段一律当 false，不抛异常")
    void fromMapMissingFields() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("removePageNumbers", true);

        ParseConfig config = ParseConfig.fromMap(raw);

        assertThat(config.removePageNumbers()).isTrue();
        assertThat(config.removeHeaderFooter()).isFalse();
        assertThat(config.removeDuplicateBlocks()).isFalse();
        assertThat(config.tableDualVersion()).isFalse();
        assertThat(config.contextEnhancement()).isFalse();
    }

    @Test
    @DisplayName("读库：空 map / null 返回 null（交由调用方回落默认）")
    void fromMapEmpty() {
        assertThat(ParseConfig.fromMap(null)).isNull();
        assertThat(ParseConfig.fromMap(Map.of())).isNull();
    }

    @Test
    @DisplayName("读库：脏值（字符串 true）按 true 处理，不崩")
    void fromMapDirtyValue() {
        ParseConfig config = ParseConfig.fromMap(Map.of("tableDualVersion", "true"));

        assertThat(config.tableDualVersion()).isTrue();
    }

    @Test
    @DisplayName("落库：toMap 字段齐全（含两个云端开关），便于前端回显")
    void toMapHasAllFields() {
        Map<String, Object> map = ParseConfig.defaults().toMap();

        assertThat(map).containsOnlyKeys("removeHeaderFooter", "removePageNumbers",
                "removeDuplicateBlocks", "tableDualVersion", "contextEnhancement",
                "cloudOcr", "cloudVlm", "vlmModelConfigId");
        assertThat(map.get("removeHeaderFooter")).isEqualTo(false);
        assertThat(map.get("cloudOcr")).isEqualTo(false);
    }

    @Test
    @DisplayName("云端开关：VLM 依赖 OCR，只存 VLM=true 时读回视为关闭")
    void cloudVlmRequiresCloudOcr() {
        ParseConfig onlyVlm = ParseConfig.fromMap(Map.of("cloudVlm", true));
        assertThat(onlyVlm.cloudOcr()).isFalse();
        assertThat(onlyVlm.cloudVlm()).isFalse();

        ParseConfig both = ParseConfig.fromMap(Map.of("cloudOcr", true, "cloudVlm", true));
        assertThat(both.cloudOcr()).isTrue();
        assertThat(both.cloudVlm()).isTrue();
    }

    @Test
    @DisplayName("落库往返：fromMap(toMap(x)) == x")
    void roundTrip() {
        ParseConfig config = new ParseConfig(true, false, true, true, false);

        assertThat(ParseConfig.fromMap(config.toMap())).isEqualTo(config);
    }
}
