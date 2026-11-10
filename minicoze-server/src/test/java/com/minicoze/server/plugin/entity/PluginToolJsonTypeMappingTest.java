package com.minicoze.server.plugin.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.PreparedStatement;
import java.sql.ResultSet;

import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.postgresql.util.PGobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.mybatis.JsonNodeTypeHandler;

class PluginToolJsonTypeMappingTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void parametersAndOutputSchemaUsePostgresJsonParameter() throws Exception {
        JsonNode parameters = objectMapper.readTree(
                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}");
        JsonNode outputSchema = objectMapper.readTree(
                "{\"type\":\"object\",\"properties\":{\"weather\":{\"type\":\"string\"}}}");
        PreparedStatement statement = mock(PreparedStatement.class);
        JsonNodeTypeHandler handler = new JsonNodeTypeHandler();

        handler.setNonNullParameter(statement, 1, parameters, JdbcType.OTHER);
        handler.setNonNullParameter(statement, 2, outputSchema, JdbcType.OTHER);

        assertJsonParameter(statement, 1);
        assertJsonParameter(statement, 2);
    }

    @Test
    void jsonColumnsReadBackAsJsonNode() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("parameters")).thenReturn("{\"type\":\"object\"}");
        when(resultSet.getString("output_schema")).thenReturn("{\"type\":\"object\"}");
        JsonNodeTypeHandler handler = new JsonNodeTypeHandler();

        assertThat(handler.getNullableResult(resultSet, "parameters").path("type").asText())
                .isEqualTo("object");
        assertThat(handler.getNullableResult(resultSet, "output_schema").path("type").asText())
                .isEqualTo("object");
    }

    @Test
    void entityFieldsUseReusableJsonNodeHandler() throws Exception {
        TableField parameters = PluginToolEntity.class
                .getDeclaredField("parameters")
                .getAnnotation(TableField.class);
        TableField outputSchema = PluginToolEntity.class
                .getDeclaredField("outputSchema")
                .getAnnotation(TableField.class);

        assertThat(parameters.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
        assertThat(outputSchema.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
    }

    private void assertJsonParameter(PreparedStatement statement, int index) throws Exception {
        ArgumentCaptor<PGobject> captor = ArgumentCaptor.forClass(PGobject.class);
        verify(statement).setObject(eq(index), captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("json");
    }
}
