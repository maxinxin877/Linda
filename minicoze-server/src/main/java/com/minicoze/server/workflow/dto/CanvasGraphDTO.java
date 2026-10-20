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

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getTarget() { return target; }
        public void setTarget(String target) { this.target = target; }
    }
}