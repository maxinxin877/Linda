package com.minicoze.server.workflow.dto;

/**
 * 创建插件评测数据集。
 *
 * toolCode 与 pluginId 一起进来，而不是只给工具 id：插件评测的粒度是「某个工具的调用」，
 * 而流水表、Python 侧执行接口都以 toolCode 为准，存 toolCode 才能和流水对上号。
 */
public record CreatePluginEvalDatasetRequestDTO(
        String pluginId,
        String toolCode,
        String name,
        String description
) {
}
