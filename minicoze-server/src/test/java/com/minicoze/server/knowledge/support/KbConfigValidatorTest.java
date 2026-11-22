package com.minicoze.server.knowledge.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.minicoze.server.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 库级检索参数与图标的入参校验。 */
@DisplayName("知识库建库参数校验")
class KbConfigValidatorTest {

    @Test
    @DisplayName("库级 topK 为 null 时放过（继承全局）")
    void nullTopKPasses() {
        assertThat(KbConfigValidator.checkDefaultTopK(null)).isNull();
    }

    @Test
    @DisplayName("库级 topK 边界 1 和 20 合法")
    void topKBoundariesValid() {
        assertThat(KbConfigValidator.checkDefaultTopK(1)).isEqualTo(1);
        assertThat(KbConfigValidator.checkDefaultTopK(20)).isEqualTo(20);
    }

    @Test
    @DisplayName("库级 topK 越界抛 40000")
    void topKOutOfRangeThrows() {
        assertThatThrownBy(() -> KbConfigValidator.checkDefaultTopK(0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("召回条数");
        assertThatThrownBy(() -> KbConfigValidator.checkDefaultTopK(21))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("召回条数");
    }

    @Test
    @DisplayName("库级阈值 null / 边界 0 和 1 合法")
    void thresholdBoundariesValid() {
        assertThat(KbConfigValidator.checkDefaultScoreThreshold(null)).isNull();
        assertThat(KbConfigValidator.checkDefaultScoreThreshold(0.0D)).isEqualTo(0.0D);
        assertThat(KbConfigValidator.checkDefaultScoreThreshold(1.0D)).isEqualTo(1.0D);
    }

    @Test
    @DisplayName("库级阈值越界抛 40000")
    void thresholdOutOfRangeThrows() {
        assertThatThrownBy(() -> KbConfigValidator.checkDefaultScoreThreshold(-0.1D))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分数阈值");
        assertThatThrownBy(() -> KbConfigValidator.checkDefaultScoreThreshold(1.1D))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分数阈值");
    }

    @Test
    @DisplayName("单文档命中上限：null 放过、0（关限额）与 50 边界合法")
    void maxHitsPerDocumentBoundariesValid() {
        assertThat(KbConfigValidator.checkMaxHitsPerDocument(null)).isNull();
        assertThat(KbConfigValidator.checkMaxHitsPerDocument(0)).isZero();
        assertThat(KbConfigValidator.checkMaxHitsPerDocument(50)).isEqualTo(50);
    }

    @Test
    @DisplayName("单文档命中上限越界抛 40000")
    void maxHitsPerDocumentOutOfRangeThrows() {
        assertThatThrownBy(() -> KbConfigValidator.checkMaxHitsPerDocument(-1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("命中上限");
        assertThatThrownBy(() -> KbConfigValidator.checkMaxHitsPerDocument(51))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("命中上限");
    }

    @Test
    @DisplayName("图标缺省时用默认 emoji")
    void iconDefaults() {
        KbConfigValidator.Icon icon = KbConfigValidator.checkIcon(null, null);
        assertThat(icon.type()).isEqualTo("emoji");
        assertThat(icon.value()).isEqualTo("📘");
    }

    @Test
    @DisplayName("emoji 图标原样通过")
    void emojiIconPasses() {
        KbConfigValidator.Icon icon = KbConfigValidator.checkIcon("emoji", "📗");
        assertThat(icon.type()).isEqualTo("emoji");
        assertThat(icon.value()).isEqualTo("📗");
    }

    @Test
    @DisplayName("image 图标必须是 http/https URL")
    void imageIconMustBeHttpUrl() {
        KbConfigValidator.Icon icon = KbConfigValidator.checkIcon(
                "image", "https://example.com/a.png");
        assertThat(icon.type()).isEqualTo("image");

        assertThatThrownBy(() -> KbConfigValidator.checkIcon("image", "javascript:alert(1)"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("http/https");
        assertThatThrownBy(() -> KbConfigValidator.checkIcon("image", "/local/path.png"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("http/https");
    }

    @Test
    @DisplayName("非法图标类型抛 40000")
    void illegalIconTypeThrows() {
        assertThatThrownBy(() -> KbConfigValidator.checkIcon("svg", "x"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("图标类型非法");
    }

    @Test
    @DisplayName("emoji 图标过长（误传长文本）抛 40000")
    void tooLongEmojiThrows() {
        assertThatThrownBy(() -> KbConfigValidator.checkIcon("emoji", "这是一段很长的文字不是emoji"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("单个 emoji");
    }
}
