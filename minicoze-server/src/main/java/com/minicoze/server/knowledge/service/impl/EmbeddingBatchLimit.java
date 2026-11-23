package com.minicoze.server.knowledge.service.impl;

/**
 * 单批向量化的条数上限。
 *
 * 为什么上限必须写死在代码里（而不是只改配置默认值）：
 * OpenAI 兼容的 {@code /embeddings} 各家对「单次请求 input 数组的条数」上限不同 ——
 * DashScope（百炼）text-embedding-v3/v4 是 10 条，多一条就返回 HTTP 400
 * （{@code batch size is invalid, it should not be larger than 10}）。
 * 而 HTTP 400 在本项目被归为「不可重试」（见 {@link EmbeddingHttpFailure}），
 * 整批判失败会直接把整篇文档在 EMBEDDING 阶段判成 FAILED，
 * 表现为「文档只要切出超过 10 个切片就必然入库失败」。
 *
 * 只把配置默认值从 32 调成 10 是不够的：环境变量、{@code .env.local}、复制来的配置模板
 * 都能把它调回去，等于把「整库文档批量失败」的风险继续留在配置上。
 * 所以这里的口径是：配置只能把批次调小，永远不能突破这个闸门。
 */
final class EmbeddingBatchLimit {

    /**
     * 服务商安全上限：单次请求的 input 条数不得超过此值。
     *
     * 取 10 的依据是 DashScope 百炼的实测上限（也是主流 OpenAI 兼容服务商里最紧的一档）；
     * 宁可多发几次请求，也不要整篇文档判失败 —— 失败的成本远高于多几次 HTTP 往返。
     */
    static final int MAX_INPUTS_PER_REQUEST = 10;

    private EmbeddingBatchLimit() {
    }

    /**
     * 算出实际生效的批大小。
     *
     * @param configured 配置里给的批大小；非正数视为「没配」，按上限走
     * @return 实际使用的每批条数，落在 [1, {@link #MAX_INPUTS_PER_REQUEST}] 之间
     */
    static int effectiveBatchSize(int configured) {
        int desired = configured <= 0 ? MAX_INPUTS_PER_REQUEST : configured;
        return Math.min(desired, MAX_INPUTS_PER_REQUEST);
    }
}
