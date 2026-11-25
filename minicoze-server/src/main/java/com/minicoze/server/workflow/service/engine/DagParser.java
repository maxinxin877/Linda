package com.minicoze.server.workflow.service.engine;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.workflow.dto.CanvasGraphDTO;

import java.util.*;

public class DagParser {

    /**
     * 校验并生成执行顺序（完整图，不做分支裁剪）。
     *
     * <p>保留这个入口是给「运行前一次性校验」用的：单起点、无环、边不指向不存在节点。
     * 运行期逐节点取下一个可执行节点时用 {@link #getExecutionOrder(CanvasGraphDTO, Set)}。
     */
    public static List<String> getExecutionOrder(CanvasGraphDTO graph) {
        assertSingleStart(graph);
        return getExecutionOrder(graph, Set.of());
    }

    /**
     * 计算可执行顺序，<b>剔除已判定跳过的节点及其所有出边</b>。
     *
     * <p>为什么用「从图里摘掉」而不是「在循环里判断该不该跑」：条件分支未命中的是一整段
     * 下游子图，摘掉之后剩下的是一张干净的 DAG，拓扑排序仍然成立；放在循环里判断，
     * 每个节点都要自己反推「我上游是不是被跳过了」，容易漏。
     *
     * <p>只排序，不做「单起点」校验 —— 摘掉已执行/跳过的节点后，入度为 0 的节点可能不止一个，
     * 这是正常现象，不是错误。
     *
     * @param skipped 已确定跳过的节点 id（可为 null）
     * @throws BusinessException 画布为空、连线指向不存在的节点、剩余子图有环
     */
    public static List<String> getExecutionOrder(CanvasGraphDTO graph, Set<String> skipped) {
        if (graph.getNodes() == null || graph.getNodes().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "画布不能为空");
        }
        Set<String> excluded = (skipped == null) ? Set.of() : skipped;

        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adjList = new HashMap<>();
        Set<String> allNodeIds = new HashSet<>();
        List<String> activeNodeIds = new ArrayList<>();

        for (CanvasGraphDTO.Node node : graph.getNodes()) {
            String id = node.getId();
            if (id == null || id.trim().isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "存在没有 ID 的节点");
            }
            allNodeIds.add(id);
            if (excluded.contains(id)) {
                continue;
            }
            activeNodeIds.add(id);
            inDegree.put(id, 0);
            adjList.put(id, new ArrayList<>());
        }

        if (graph.getEdges() != null) {
            for (CanvasGraphDTO.Edge edge : graph.getEdges()) {
                String source = edge.getSource();
                String target = edge.getTarget();

                if (!allNodeIds.contains(source) || !allNodeIds.contains(target)) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID,
                            "连线指向了不存在的节点: " + source + " -> " + target);
                }
                // 一端被跳过 → 这条边在本次运行里不存在，直接忽略（不算错误）
                if (!inDegree.containsKey(source) || !inDegree.containsKey(target)) {
                    continue;
                }

                adjList.get(source).add(target);
                inDegree.put(target, inDegree.get(target) + 1);
            }
        }

        Queue<String> queue = new LinkedList<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.offer(entry.getKey());
            }
        }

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

        if (executionOrder.size() != activeNodeIds.size()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "工作流存在循环依赖（有环），无法执行");
        }
        return executionOrder;
    }

    /**
     * 全图必须「有且仅有一个开始节点」——入度为 0 的节点恰好一个。
     *
     * <p>只在运行开始时校验一次：分支裁剪后再算入度，出现多个入度为 0 的节点是正常的，
     * 不能拿这条规则去卡裁剪后的子图。
     */
    public static void assertSingleStart(CanvasGraphDTO graph) {
        assertSingleStart(graph, Set.of());
    }

    /**
     * 同上，但忽略一组「不参与主流程」的节点（循环体）。
     *
     * <p>循环体节点按约定不接任何主流程连线，因此入度天然是 0，
     * 会让「入度为 0 的节点恰好一个」误判成两个起点。它只由循环节点驱动，
     * 不该参与起点计数；但连线指向真正不存在的节点仍然要报错。
     *
     * @param ignored 不参与起点计数的节点 id（如所有循环体节点）
     */
    public static void assertSingleStart(CanvasGraphDTO graph, Set<String> ignored) {
        if (graph.getNodes() == null || graph.getNodes().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "画布不能为空");
        }
        Set<String> excluded = ignored == null ? Set.of() : ignored;

        Map<String, Integer> inDegree = new HashMap<>();
        for (CanvasGraphDTO.Node node : graph.getNodes()) {
            String id = node.getId();
            if (id == null || id.trim().isEmpty()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "存在没有 ID 的节点");
            }
            if (!excluded.contains(id)) {
                inDegree.put(id, 0);
            }
        }

        if (graph.getEdges() != null) {
            for (CanvasGraphDTO.Edge edge : graph.getEdges()) {
                boolean knownSource = inDegree.containsKey(edge.getSource()) || excluded.contains(edge.getSource());
                boolean knownTarget = inDegree.containsKey(edge.getTarget()) || excluded.contains(edge.getTarget());
                if (!knownSource || !knownTarget) {
                    throw new BusinessException(ErrorCode.PARAM_INVALID,
                            "连线指向了不存在的节点: " + edge.getSource() + " -> " + edge.getTarget());
                }
                if (!inDegree.containsKey(edge.getSource()) || !inDegree.containsKey(edge.getTarget())) {
                    // 一端是循环体：那条边不参与主流程度数统计
                    continue;
                }
                inDegree.put(edge.getTarget(), inDegree.get(edge.getTarget()) + 1);
            }
        }

        List<String> zeroDegree = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                zeroDegree.add(entry.getKey());
            }
        }
        if (zeroDegree.size() != 1) {
            // 列出具体是哪些节点：孤立节点（画了没连线）与「两个开始节点」表现一样，
            // 只说「必须有且仅有一个开始节点」会让人找不到是哪个节点没接线
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "工作流必须有且仅有一个开始节点（入度为 0 的节点: " + zeroDegree + "）");
        }
    }
}
