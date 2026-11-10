package com.minicoze.server.plugin.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.sql.PreparedStatement;

import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.postgresql.util.PGobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;

class PluginInvocationJsonTypeMappingTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void argsAndOutputSummaryAreMappedAsPostgresJson() throws Exception {
        PluginInvocationEntity entity = new PluginInvocationEntity();
        entity.setArgsSummary(objectMapper.readTree("{\"city\":\"Shanghai\"}"));
        entity.setOutputSummary(objectMapper.readTree("{\"temperature\":18}"));
        PreparedStatement statement = mock(PreparedStatement.class);
        JsonNodeTypeHandler handler = new JsonNodeTypeHandler();

        handler.setNonNullParameter(statement, 1, entity.getArgsSummary(), JdbcType.OTHER);
        handler.setNonNullParameter(statement, 2, entity.getOutputSummary(), JdbcType.OTHER);

        assertJsonParameter(statement, 1);
        assertJsonParameter(statement, 2);
    }

    @Test
    void entityFieldsUseReusableJsonNodeHandler() throws Exception {
        TableField argsSummary = PluginInvocationEntity.class
                .getDeclaredField("argsSummary")
                .getAnnotation(TableField.class);
        TableField outputSummary = PluginInvocationEntity.class
                .getDeclaredField("outputSummary")
                .getAnnotation(TableField.class);

        assertThat(argsSummary.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
        assertThat(outputSummary.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
    }

    private void assertJsonParameter(PreparedStatement statement, int index) throws Exception {
        ArgumentCaptor<PGobject> captor = ArgumentCaptor.forClass(PGobject.class);
        verify(statement).setObject(eq(index), captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("json");
    }
}
