package com.minicoze.server.common.mybatis;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.postgresql.util.PGobject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Writes JsonNode values using PostgreSQL's native JSON parameter type. */
public class JsonNodeTypeHandler extends BaseTypeHandler<JsonNode> {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final String postgresType;

    public JsonNodeTypeHandler() {
        this("json");
    }

    protected JsonNodeTypeHandler(String postgresType) {
        this.postgresType = postgresType;
    }

    @Override
    public void setNonNullParameter(
            PreparedStatement ps, int i, JsonNode parameter, JdbcType jdbcType) throws SQLException {
        PGobject json = new PGobject();
        json.setType(postgresType);
        try {
            json.setValue(OBJECT_MAPPER.writeValueAsString(parameter));
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法序列化 PostgreSQL JSON 参数", ex);
        }
        ps.setObject(i, json);
    }

    @Override
    public JsonNode getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return read(rs.getString(columnName));
    }

    @Override
    public JsonNode getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return read(rs.getString(columnIndex));
    }

    @Override
    public JsonNode getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return read(cs.getString(columnIndex));
    }

    private JsonNode read(String value) throws SQLException {
        if (value == null) return null;
        try {
            return OBJECT_MAPPER.readTree(value);
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法解析 PostgreSQL JSON 参数", ex);
        }
    }
}
