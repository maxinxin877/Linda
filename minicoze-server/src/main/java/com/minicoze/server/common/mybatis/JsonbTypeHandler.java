package com.minicoze.server.common.mybatis;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.postgresql.util.PGobject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Writes JSON values as PostgreSQL jsonb rather than varchar parameters. */
public class JsonbTypeHandler extends BaseTypeHandler<Map<String, Object>> {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Map<String, Object> parameter, JdbcType jdbcType)
            throws SQLException {
        PGobject json = new PGobject();
        json.setType("jsonb");
        try {
            json.setValue(objectMapper.writeValueAsString(parameter));
        } catch (JsonProcessingException ex) {
            throw new SQLException("无法序列化 JSONB 配置", ex);
        }
        ps.setObject(i, json);
    }

    @Override public Map<String, Object> getNullableResult(ResultSet rs, String columnName) throws SQLException { return read(rs.getString(columnName)); }
    @Override public Map<String, Object> getNullableResult(ResultSet rs, int columnIndex) throws SQLException { return read(rs.getString(columnIndex)); }
    @Override public Map<String, Object> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException { return read(cs.getString(columnIndex)); }

    private Map<String, Object> read(String value) throws SQLException {
        if (value == null) return null;
        try { return objectMapper.readValue(value, Map.class); }
        catch (JsonProcessingException ex) { throw new SQLException("无法解析 JSONB 配置", ex); }
    }
}
