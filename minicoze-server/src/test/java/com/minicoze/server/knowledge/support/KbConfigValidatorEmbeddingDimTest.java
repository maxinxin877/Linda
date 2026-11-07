package com.minicoze.server.knowledge.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.minicoze.server.common.exception.BusinessException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 建库时的向量维度校验。
 *
 * <p>核心约束：选中维度必须落在「模型支持的档位集合」里，
 * 且必须已建 HNSW 索引（否则库建出来但检索退化成顺序扫描）。
 */
class KbConfigValidatorEmbeddingDimTest {

    @Test
    @DisplayName("不指定维度时用模型默认维度")
    void nullUsesModelDefault() {
        assertEquals(1024, KbConfigValidator.checkEmbeddingDim(null, 1024, "256,512,1024,1536"));
        assertEquals(1024, KbConfigValidator.checkEmbeddingDim(null, 1024, null));
    }

    @Test
    @DisplayName("模型没配档位时只接受默认维度")
    void noDimsCsvOnlyAcceptsDefault() {
        assertEquals(1024, KbConfigValidator.checkEmbeddingDim(1024, 1024, null));
        assertEquals(1024, KbConfigValidator.checkEmbeddingDim(1024, 1024, ""));
        BusinessException e = assertThrows(BusinessException.class,
                () -> KbConfigValidator.checkEmbeddingDim(512, 1024, null));
        assertTrue(e.getMessage().contains("512"), e.getMessage());
    }

    @Test
    @DisplayName("档位内的维度可正常选择")
    void acceptsSupportedDim() {
        assertEquals(512, KbConfigValidator.checkEmbeddingDim(512, 1024, "256,512,1024,1536"));
        assertEquals(1536, KbConfigValidator.checkEmbeddingDim(1536, 1024, "256,512,1024,1536"));
        assertEquals(256, KbConfigValidator.checkEmbeddingDim(256, 1024, "256,512,1024,1536"));
    }

    @Test
    @DisplayName("档位外的维度被拒绝，且错误信息列出可用档位")
    void rejectsUnsupportedDim() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> KbConfigValidator.checkEmbeddingDim(768, 1024, "256,512,1024,1536"));
        assertTrue(e.getMessage().contains("768"), e.getMessage());
        assertTrue(e.getMessage().contains("256"), e.getMessage());
    }

    @Test
    @DisplayName("档位在集合里但没建 ANN 索引时也被拒绝")
    void rejectsDimWithoutAnnIndex() {
        // 2048 在模型档位里，但 pgvector HNSW 索引上限是 2000，没建索引
        BusinessException e = assertThrows(BusinessException.class,
                () -> KbConfigValidator.checkEmbeddingDim(2048, 1024, "1024,2048"));
        assertTrue(e.getMessage().contains("2048"), e.getMessage());
        assertTrue(e.getMessage().contains("顺序扫描"), e.getMessage());
    }

    @Test
    @DisplayName("模型默认维度不受索引白名单约束")
    void modelDefaultBypassesIndexWhitelist() {
        // 默认维度是模型自身决定的，即便没建索引也允许（存量库本来就存在这种）
        assertEquals(768, KbConfigValidator.checkEmbeddingDim(null, 768, "768"));
        assertEquals(768, KbConfigValidator.checkEmbeddingDim(768, 768, "768"));
    }

    @Test
    @DisplayName("解析档位：合并默认维度、去重、忽略脏数据")
    void parsesDims() {
        assertEquals(List.of(256, 512, 1024), KbConfigValidator.parseSupportedDims(1024, "1024,512,256"));
        // 默认维度即使不在 CSV 里也必须可用
        assertEquals(List.of(512, 1024), KbConfigValidator.parseSupportedDims(1024, "512"));
        // 脏数据跳过，不让整个模型不可用
        assertEquals(List.of(1024), KbConfigValidator.parseSupportedDims(1024, "abc,1024,,-5"));
        assertEquals(List.of(), KbConfigValidator.parseSupportedDims(null, null));
    }

    @Test
    @DisplayName("CSV 里带空格也能正确解析")
    void parsesDimsWithSpaces() {
        assertEquals(List.of(256, 512, 1024),
                KbConfigValidator.parseSupportedDims(1024, " 256 , 512 ,1024 "));
    }
}
