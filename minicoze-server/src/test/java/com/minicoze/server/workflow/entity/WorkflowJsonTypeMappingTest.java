package com.minicoze.server.workflow.entity;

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
import com.minicoze.server.common.mybatis.JsonbNodeTypeHandler;

class WorkflowJsonTypeMappingTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void definitionUsesPostgresJsonParameter() throws Exception {
        JsonNode definition = objectMapper.readTree("{\"nodes\":[],\"edges\":[]}");
        PreparedStatement statement = mock(PreparedStatement.class);

        new JsonNodeTypeHandler().setNonNullParameter(statement, 1, definition, JdbcType.OTHER);

        PGobject value = captureJsonParameter(statement, 1);
        assertThat(value.getType()).isEqualTo("json");
        assertThat(objectMapper.readTree(value.getValue())).isEqualTo(definition);
    }

    @Test
    void inputSchemaUsesPostgresJsonbParameter() throws Exception {
        JsonNode schema = objectMapper.readTree("{\"type\":\"object\"}");
        PreparedStatement statement = mock(PreparedStatement.class);

        new JsonbNodeTypeHandler().setNonNullParameter(statement, 1, schema, JdbcType.OTHER);

        PGobject value = captureJsonParameter(statement, 1);
        assertThat(value.getType()).isEqualTo("jsonb");
        assertThat(objectMapper.readTree(value.getValue())).isEqualTo(schema);
    }

    @Test
    void handlerReadsJsonColumnBackToJsonNode() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("definition")).thenReturn("{\"nodes\":[{\"id\":\"start\"}]}");

        JsonNode result = new JsonNodeTypeHandler().getNullableResult(resultSet, "definition");

        assertThat(result.path("nodes").get(0).path("id").asText()).isEqualTo("start");
    }

    @Test
    void workflowEntitySelectsMatchingHandlers() throws Exception {
        TableField definition = WorkflowEntity.class
                .getDeclaredField("definition")
                .getAnnotation(TableField.class);
        TableField inputSchema = WorkflowEntity.class
                .getDeclaredField("inputSchema")
                .getAnnotation(TableField.class);

        assertThat(definition.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
        assertThat(inputSchema.typeHandler()).isEqualTo(JsonbNodeTypeHandler.class);
    }

    @Test
    void workflowRunInputAndOutputUsePostgresJsonParameter() throws Exception {
        JsonNode input = objectMapper.readTree("{\"question\":\"hello\"}");
        JsonNode output = objectMapper.readTree("{\"answer\":\"world\"}");
        PreparedStatement statement = mock(PreparedStatement.class);
        JsonNodeTypeHandler handler = new JsonNodeTypeHandler();

        handler.setNonNullParameter(statement, 1, input, JdbcType.OTHER);
        handler.setNonNullParameter(statement, 2, output, JdbcType.OTHER);

        assertThat(captureJsonParameter(statement, 1).getType()).isEqualTo("json");
        assertThat(captureJsonParameter(statement, 2).getType()).isEqualTo("json");
    }

    @Test
    void workflowRunEntitySelectsJsonNodeHandler() throws Exception {
        TableField input = WorkflowRunEntity.class
                .getDeclaredField("input")
                .getAnnotation(TableField.class);
        TableField output = WorkflowRunEntity.class
                .getDeclaredField("output")
                .getAnnotation(TableField.class);

        assertThat(input.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
        assertThat(output.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
    }

    @Test
    void workflowRunNodeInputAndOutputUsePostgresJsonParameter() throws Exception {
        JsonNode input = objectMapper.readTree("{\"node\":\"start\"}");
        JsonNode output = objectMapper.readTree("{\"result\":\"ok\"}");
        PreparedStatement statement = mock(PreparedStatement.class);
        JsonNodeTypeHandler handler = new JsonNodeTypeHandler();

        handler.setNonNullParameter(statement, 1, input, JdbcType.OTHER);
        handler.setNonNullParameter(statement, 2, output, JdbcType.OTHER);

        assertThat(captureJsonParameter(statement, 1).getType()).isEqualTo("json");
        assertThat(captureJsonParameter(statement, 2).getType()).isEqualTo("json");
    }

    @Test
    void workflowRunNodeEntitySelectsJsonNodeHandler() throws Exception {
        TableField input = WorkflowRunNodeEntity.class
                .getDeclaredField("input")
                .getAnnotation(TableField.class);
        TableField output = WorkflowRunNodeEntity.class
                .getDeclaredField("output")
                .getAnnotation(TableField.class);

        assertThat(input.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
        assertThat(output.typeHandler()).isEqualTo(JsonNodeTypeHandler.class);
    }

    private PGobject captureJsonParameter(PreparedStatement statement, int index) throws Exception {
        ArgumentCaptor<PGobject> captor = ArgumentCaptor.forClass(PGobject.class);
        verify(statement).setObject(eq(index), captor.capture());
        return captor.getValue();
    }
}
