package com.minicoze.server.knowledge.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.model.BusinessException;
import com.minicoze.server.knowledge.dto.BindingItemDTO;
import com.minicoze.server.knowledge.entity.AgentKbBindingEntity;
import com.minicoze.server.knowledge.entity.KnowledgeBaseEntity;
import com.minicoze.server.knowledge.mapper.AgentKbBindingMapper;
import com.minicoze.server.knowledge.mapper.KnowledgeBaseMapper;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
@DisplayName("挂库归属：只能挂自己的库、只能解自己的绑定")
class BindingOwnershipTest {

    @Mock
    private AgentKbBindingMapper bindingMapper;
    @Mock
    private KnowledgeBaseMapper knowledgeBaseMapper;

    private BindingServiceImpl service() {
        return new BindingServiceImpl(bindingMapper, knowledgeBaseMapper);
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

    @Test
    @DisplayName("挂他人的库 → 44001，不写绑定行")
    void cannotBindOtherUsersKb() {
        login(9001L);
        when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(kb(5L, 9002L)));

        assertThatThrownBy(() -> service().addOne(77L, new BindingItemDTO(5L, null, null, null)))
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

        assertThat(service().addOne(77L, new BindingItemDTO(5L, null, null, null))).isNotNull();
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
}
