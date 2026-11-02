package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.dto.BindingReplaceDTO;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.KbBindingReadMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import com.minicoze.server.knowledge.vo.BindingVO;
import com.minicoze.server.security.JwtAuthenticationFilter;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

@ExtendWith(MockitoExtension.class)
@DisplayName("挂库归属：只能挂自己的库、只能解自己的绑定")
class BindingOwnershipTest {

    @Mock
    private KbBindingReadMapper bindingMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;

    private BindingServiceImpl service() {
        return new BindingServiceImpl(bindingMapper, knowledgeBaseMapper);
    }

    private AgentKbBindingEntity binding(Long id, Long kbId, Long owner) {
        AgentKbBindingEntity binding = new AgentKbBindingEntity();
        binding.setId(id);
        binding.setAgentId(77L);
        binding.setKnowledgeBaseId(kbId);
        binding.setEnabled(true);
        binding.setCreatedBy(owner);
        return binding;
    }

    private KnowledgeBaseEntity kb(Long id, Long owner) {
        KnowledgeBaseEntity kb = new KnowledgeBaseEntity();
        kb.setId(id);
        kb.setName("kb");
        kb.setStatus("ACTIVE");
        kb.setCreatedBy(owner);
        return kb;
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void login(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    /** 内部服务身份（X-Service-Token 通道）：principal 不是数字，取不到 userId */
    private void loginInternal() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        JwtAuthenticationFilter.SERVICE_PRINCIPAL, null,
                        // 🔴 必须带 ROLE_INTERNAL_SERVICE：CurrentUserHolder.isInternalService()
                        //    除比对 principal 名字外还要校验该角色（合并核心 A 后收紧）。
                        //    传 List.of() 会让内部通道判定失败，所有 internal 用例全红。
                        List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_SERVICE"))));
    }

    @Test
    @DisplayName("挂他人的库 → 44001，不写绑定行")
    void cannotBindOtherUsersKb() {
        login(9001L);
        when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(kb(5L, 9002L)));

        assertThatThrownBy(() -> service().addOne(77L, new BindingItemDTO("5", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND));
        verify(bindingMapper, never()).insert(any(AgentKbBindingEntity.class));
    }

    @Test
    @DisplayName("挂自己的库 → 成功写入绑定行")
    void canBindOwnKb() {
        login(9001L);
        when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(kb(5L, 9001L)));

        assertThat(service().addOne(77L, new BindingItemDTO("5", null, null, null))).isNotNull();
        verify(bindingMapper).insert(any(AgentKbBindingEntity.class));
    }

    @Test
    @DisplayName("解他人的绑定 → 40300，不软删")
    void cannotUnbindOtherUsersBinding() {
        login(9001L);
        AgentKbBindingEntity binding = new AgentKbBindingEntity();
        binding.setId(11L);
        binding.setAgentId(77L);
        binding.setKnowledgeBaseId(5L);
        binding.setCreatedBy(9002L);
        when(bindingMapper.selectAnyByAgentAndKb(77L, 5L)).thenReturn(binding);

        assertThatThrownBy(() -> service().unbindOne(77L, 5L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN));
        verify(bindingMapper, never()).softDeleteOne(anyLong(), anyLong());
    }

    @Test
    @DisplayName("解自己的绑定 → 成功软删")
    void canUnbindOwnBinding() {
        login(9001L);
        AgentKbBindingEntity binding = new AgentKbBindingEntity();
        binding.setId(11L);
        binding.setAgentId(77L);
        binding.setKnowledgeBaseId(5L);
        binding.setCreatedBy(9001L);
        when(bindingMapper.selectAnyByAgentAndKb(77L, 5L)).thenReturn(binding);

        service().unbindOne(77L, 5L);
        verify(bindingMapper).softDeleteOne(77L, 5L);
    }

    @Test
    @DisplayName("created_by 为空的历史行视为无主绑定，允许解绑")
    void canUnbindBindingWithoutOwner() {
        login(9001L);
        when(bindingMapper.selectAnyByAgentAndKb(77L, 5L)).thenReturn(binding(11L, 5L, null));

        service().unbindOne(77L, 5L);

        verify(bindingMapper).softDeleteOne(77L, 5L);
    }

    @Test
    @DisplayName("复活历史行时归属同步给当前用户")
    void reviveSyncsOwnershipToCurrentUser() {
        login(9001L);
        when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(kb(5L, 9001L)));
        AgentKbBindingEntity legacy = binding(11L, 5L, 9002L);
        legacy.setDeletedAt(LocalDateTime.now());
        when(bindingMapper.selectAnyByAgentAndKb(77L, 5L)).thenReturn(legacy);

        service().addOne(77L, new BindingItemDTO("5", null, null, null));

        verify(bindingMapper).revive(11L, true, null, null);
        ArgumentCaptor<UpdateWrapper<AgentKbBindingEntity>> captor =
                ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(bindingMapper).update(isNull(), captor.capture());
        assertThat(captor.getValue().getSqlSet()).contains("created_by");
        assertThat(captor.getValue().getParamNameValuePairs().values()).contains(9001L);
        verify(bindingMapper, never()).insert(any(AgentKbBindingEntity.class));
    }

    @Test
    @DisplayName("replaceAll 只清自己创建的绑定，别人挂的不受影响")
    void replaceAllOnlyCleansOwnBindings() {
        login(9001L);
        when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(kb(5L, 9001L)));
        when(bindingMapper.selectActiveByAgent(77L)).thenReturn(List.of(
                binding(21L, 9L, 9001L),
                binding(22L, 10L, 9002L)));
        when(bindingMapper.selectAnyByAgentAndKb(77L, 5L)).thenReturn(null);

        service().replaceAll(77L, new BindingReplaceDTO(List.of(new BindingItemDTO("5", null, null, null))));

        // 自己的旧绑定被清掉，他人挂的绑定行不受影响
        verify(bindingMapper).softDeleteOne(77L, 9L);
        verify(bindingMapper, never()).softDeleteOne(77L, 10L);
        verify(bindingMapper, never()).softDeleteAllByAgent(anyLong());
        verify(bindingMapper, never()).softDeleteByAgentExcluding(anyLong(), anyList());
        verify(bindingMapper).insert(any(AgentKbBindingEntity.class));
    }

    @Test
    @DisplayName("管理页只返回自己挂的绑定")
    void listFiltersByOwnerInManagement() {
        login(9001L);
        when(bindingMapper.selectActiveByAgent(77L)).thenReturn(List.of(
                binding(11L, 5L, 9001L),
                binding(12L, 9L, 9002L)));
        when(knowledgeBaseMapper.selectBatchIds(anyList()))
                .thenReturn(List.of(kb(5L, 9001L), kb(9L, 9002L)));

        List<BindingVO> management = service().list(77L, "management");
        assertThat(management).hasSize(1);
        assertThat(management.get(0).knowledgeBaseId()).isEqualTo("5");
    }

    @Test
    @DisplayName("runtime 模式同样只返回自己挂的绑定，不泄露他人绑定")
    void listFiltersByOwnerInRuntimeToo() {
        login(9001L);
        when(bindingMapper.selectActiveByAgent(77L)).thenReturn(List.of(
                binding(11L, 5L, 9001L),
                binding(12L, 9L, 9002L)));
        when(knowledgeBaseMapper.selectBatchIds(anyList()))
                .thenReturn(List.of(kb(5L, 9001L), kb(9L, 9002L)));

        List<BindingVO> runtime = service().list(77L, "runtime");
        assertThat(runtime).extracting(BindingVO::knowledgeBaseId).containsExactly("5");
    }

    @Test
    @DisplayName("内部服务通道查 runtime 不过滤归属")
    void internalChannelRuntimeIsNotOwnerFiltered() {
        loginInternal();
        when(bindingMapper.selectActiveByAgent(77L)).thenReturn(List.of(
                binding(11L, 5L, 9001L),
                binding(12L, 9L, 9002L)));
        when(knowledgeBaseMapper.selectBatchIds(anyList()))
                .thenReturn(List.of(kb(5L, 9001L), kb(9L, 9002L)));

        List<BindingVO> runtime = service().list(77L, "runtime");
        assertThat(runtime).extracting(BindingVO::knowledgeBaseId).containsExactlyInAnyOrder("5", "9");
    }

    @Test
    @DisplayName("未登录挂库 → 40100，不是 44001；且不查库")
    void addOneWithoutUserIdRaisesUnauthorized() {
        // 不设置任何身份：既没有用户身份，也不是内部服务身份
        assertThatThrownBy(() -> service().addOne(77L, new BindingItemDTO("5", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
        // 先认证后查库：没认证就不该碰库，否则 401/44001 的差别会暴露库的存在性
        verify(knowledgeBaseMapper, never()).selectList(any());
        verify(bindingMapper, never()).insert(any(AgentKbBindingEntity.class));
    }

    @Test
    @DisplayName("未登录解绑 → 40100，不是 40300/静默成功；且不查库")
    void unbindWithoutUserIdRaisesUnauthorized() {
        assertThatThrownBy(() -> service().unbindOne(77L, 5L))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
        verify(bindingMapper, never()).selectAnyByAgentAndKb(anyLong(), anyLong());
        verify(bindingMapper, never()).softDeleteOne(anyLong(), anyLong());
    }
}
