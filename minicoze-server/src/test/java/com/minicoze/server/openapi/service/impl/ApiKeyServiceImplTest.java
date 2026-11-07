package com.minicoze.server.openapi.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.dto.CreateApiKeyRequestDTO;
import com.minicoze.server.openapi.dto.PageRequestDTO;
import com.minicoze.server.openapi.entity.ApiKey;
import com.minicoze.server.openapi.mapper.ApiKeyMapper;
import com.minicoze.server.openapi.util.ApiKeyUtil;
import com.minicoze.server.openapi.vo.ApiKeyVO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * API Key 服务的两条硬约束：幂等重放与跨用户隔离。
 *
 * 两者都只用 mapper 交互就能验证，不需要真库：
 * 幂等靠「同一 Idempotency-Key 二次调用返回同一 id 且不再发明文」，
 * 隔离靠「id + userId 组合查不到就按不存在处理」，返回同一个 404 不泄露归属。
 */
class ApiKeyServiceImplTest {

    private static final String SALT = "unit-test-salt";

    /**
     * LambdaQueryWrapper 要把方法引用解析成列名，必须能查到实体元数据。
     * 不启动 Spring 时这份缓存是空的，getSqlSegment() 会抛
     * "can not find lambda cache for this entity"。
     */
    @BeforeAll
    static void initTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ApiKey.class);
    }

    private final ApiKeyMapper apiKeyMapper = mock(ApiKeyMapper.class);

    private final ApiKeyServiceImpl service =
            new ApiKeyServiceImpl(apiKeyMapper, new ApiKeyUtil(SALT));

    @Test
    void sameIdempotencyKeyReturnsSameRecordWithoutSecretOnReplay() {
        CreateApiKeyRequestDTO dto = new CreateApiKeyRequestDTO("测试 Key", 10, 1000);

        // 首次：幂等键查不到，insert 时分配主键
        when(apiKeyMapper.selectOne(any())).thenReturn(null);
        doAnswer(invocation -> {
            ApiKey entity = invocation.getArgument(0);
            entity.setId(100L);
            return 1;
        }).when(apiKeyMapper).insert(any(ApiKey.class));

        ApiKeyVO first = service.create(1L, dto, "idem-1");

        assertEquals("100", first.id());
        assertNotNull(first.secret(), "首次创建必须返回明文，这是调用方唯一一次拿到它的机会");

        // 重放：同一幂等键命中已有记录
        when(apiKeyMapper.selectOne(any())).thenReturn(ownedKey());

        ApiKeyVO replay = service.create(1L, dto, "idem-1");

        assertEquals("100", replay.id(), "幂等重放必须回吐第一次的记录");
        assertNull(replay.secret(), "重放不能再次返回明文，库里只有哈希");
        verify(apiKeyMapper, times(1)).insert(any(ApiKey.class));
    }

    @Test
    void overlongIdempotencyKeyIsRejectedAsParamInvalid() {
        CreateApiKeyRequestDTO dto = new CreateApiKeyRequestDTO("测试 Key", 10, 1000);
        String tooLong = "x".repeat(65);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(1L, dto, tooLong));

        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
        verify(apiKeyMapper, never()).insert(any(ApiKey.class));
    }

    @Test
    void otherUsersKeyIsReportedAsNotFound() {
        // id + userId 组合查不到：别人的 Key 与不存在的 Key 必须表现一致
        when(apiKeyMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.detail(2L, 100L));

        assertEquals(ErrorCode.NOT_FOUND, ex.getErrorCode());
    }

    @Test
    void otherUsersKeyCannotBeRevoked() {
        when(apiKeyMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.revoke(2L, 100L));

        assertEquals(ErrorCode.NOT_FOUND, ex.getErrorCode());
        verify(apiKeyMapper, never()).updateById(any(ApiKey.class));
    }

    @Test
    void ownerCanReadOwnKeyButNeverSeesSecret() {
        when(apiKeyMapper.selectOne(any())).thenReturn(ownedKey());

        ApiKeyVO vo = service.detail(1L, 100L);

        assertEquals("100", vo.id());
        assertNull(vo.secret(), "详情接口永远不返回明文");
        assertEquals("sk-ab", vo.keyPrefix());
    }

    @Test
    void listExcludesRevokedKeys() {
        when(apiKeyMapper.selectPage(any(), any())).thenAnswer(invocation -> {
            Page<ApiKey> page = invocation.getArgument(0);
            page.setRecords(List.of(ownedKey()));
            page.setTotal(1);
            return page;
        });

        PageRequestDTO pageReq = new PageRequestDTO();
        pageReq.setPage(1);
        pageReq.setPageSize(10);
        service.list(1L, pageReq);

        ArgumentCaptor<Wrapper<ApiKey>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(apiKeyMapper).selectPage(any(), captor.capture());
        String where = captor.getValue().getSqlSegment();
        // 撤销即删除：列表必须按状态过滤，否则界面上删完还留着一条
        assertTrue(where.contains("status"), "列表 SQL 必须带状态条件，实际：" + where);
        assertFalse(where.contains("status = "), "应该是排除 revoked，不是只查某一种状态：" + where);
    }

    private ApiKey ownedKey() {
        ApiKey key = new ApiKey();
        key.setId(100L);
        key.setUserId(1L);
        key.setName("测试 Key");
        key.setKeyPrefix("sk-ab");
        key.setKeyHash("hash");
        key.setStatus("active");
        key.setQpsLimit(10);
        key.setDailyLimit(1000);
        key.setCreatedAt(LocalDateTime.now());
        key.setUpdatedAt(LocalDateTime.now());
        return key;
    }
}
