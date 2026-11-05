package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;

import java.util.*;

public class DagParser {

    /**
     * 校验并生成执行顺序
     * @return 返回排序好的节点 ID 列表
     * @throws BusinessException 如果图有环或结构错误，抛出 40000 异常
     */
    public static List<String> getExecutionOrder(CanvasGraphDTO graph) {
        if (graph.getNodes() == null || graph.getNodes().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "画布不能为空");
        }

        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adjList = new HashMap<>();
        List<String> allNodeIds = new ArrayList<>();

        // 1. 初始化节点
        for (CanvasGraphDTO.Node node : graph.getNodes()) {
            String id = node.getId();
            if (id == null || id.trim().isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "存在没有 ID 的节点");
            }
            allNodeIds.add(id);
            inDegree.put(id, 0);
            adjList.put(id, new ArrayList<>());
        }

        // 2. 处理边，构建邻接表和入度表
        if (graph.getEdges() != null) {
            for (CanvasGraphDTO.Edge edge : graph.getEdges()) {
                String source = edge.getSource();
                String target = edge.getTarget();

                if (!inDegree.containsKey(source) || !inDegree.containsKey(target)) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID, "连线指向了不存在的节点: " + source + " -> " + target);
                }

                adjList.get(source).add(target);
                inDegree.put(target, inDegree.get(target) + 1); // 目标节点入度 +1
            }
        }

        // 3. 找起点（入度为 0 的节点）
        Queue<String> queue = new LinkedList<>();
        int startCount = 0;
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.offer(entry.getKey());
                startCount++;
            }
        }

        // 验证规则：必须只有一个起点（防止两个毫无关联的开始节点）
        if (startCount != 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "工作流必须有且仅有一个开始节点");
        }

        // 4. 拓扑排序（BFS）
        List<String> executionOrder = new ArrayList<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            executionOrder.add(current);

            for (String neighbor : adjList.get(current)) {
                inDegree.put(neighbor, inDegree.get(neighbor) - 1);
                if (inDegree.get(neighbor) == 0) {
                    queue.offer(neighbor);
                }
            }
        }

        // 5. 环检测
        if (executionOrder.size() != allNodeIds.size()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "工作流存在循环依赖（有环），无法执行");
        }

        return executionOrder;
    }
}