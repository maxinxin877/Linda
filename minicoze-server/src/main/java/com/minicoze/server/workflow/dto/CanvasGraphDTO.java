package com.minicoze.server.workflow.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

public class CanvasGraphDTO {
    private List<Node> nodes;
    private List<Edge> edges;

    public List<Node> getNodes() { return nodes; }
    public void setNodes(List<Node> nodes) { this.nodes = nodes; }
    public List<Edge> getEdges() { return edges; }
    public void setEdges(List<Edge> edges) { this.edges = edges; }

    public static class Node {
        private String id;
        private String type;
        private JsonNode position;
        private JsonNode data;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public JsonNode getPosition() { return position; }
        public void setPosition(JsonNode position) { this.position = position; }
        public JsonNode getData() { return data; }
        public void setData(JsonNode data) { this.data = data; }
    }

    public static class Edge {
        private String id;
        private String source;
        private String target;

        /**
         * 从源节点的哪个出口出来，取值 "true" / "false"。
         *
         * <p>为空表示「无条件边」——老画布没有这个字段，行为必须与一期完全一致。
         * 只有 condition 节点会产出这个值；它叫 sourceHandle（而不是 sourcePort）是为了
         * 与 React Flow 原生字段同名，前端序列化时不需要做名字转换，少一层映射就少一次
         * 「转换漏字段」的机会。
         */
        private String sourceHandle;

        /** 本期恒为空，给将来「汇聚」预留，语义与 React Flow 的 targetHandle 对齐 */
        private String targetHandle;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getTarget() { return target; }
        public void setTarget(String target) { this.target = target; }
        public String getSourceHandle() { return sourceHandle; }
        public void setSourceHandle(String sourceHandle) { this.sourceHandle = sourceHandle; }
        public String getTargetHandle() { return targetHandle; }
        public void setTargetHandle(String targetHandle) { this.targetHandle = targetHandle; }
    }
}
