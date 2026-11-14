package com.minicoze.server.common.mybatis;

/** Writes JsonNode values using PostgreSQL's native JSONB parameter type. */
public class JsonbNodeTypeHandler extends JsonNodeTypeHandler {
    public JsonbNodeTypeHandler() {
        super("jsonb");
    }
}
