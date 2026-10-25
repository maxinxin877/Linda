package com.minicoze.server.conversation.service;

import java.util.List;

import com.minicoze.server.common.model.agent.PluginToolMeta;

/**
 * 插件工具元数据端口（数据来源：核心 F）。
 *
 * 🔴 为什么不直接调 {@code plugin.service.PluginService}：对方接口上没有「批量取工具元数据」，
 * 为我们的需要去改别人接口 = 越界，且对方接口一改我们就编译失败。故沿用
 * {@link AgentInfoProvider} / {@link ModelConnectionProvider} 的做法——本模块只声明「需要什么」。
 *
 * 🔴 接入方式：核心 F 代码到位后，在 {@code conversation/service/adapter/} 加一个适配器 Bean
 * 做映射，本模块其余代码一行不改。
 *
 * 🔴 必须用 {@code ObjectProvider.getIfAvailable()} 注入：当前无实现类，直接注入会导致启动失败。
 */
public interface PluginToolPort {

    /**
     * 批量取「可用」插件工具元数据。
     *
     * 「可用」由核心 F 保证：插件层与工具层都需启用且未软删（只过滤工具不过滤插件
     * 会出现「插件已禁用但工具照发」）。
     *
     * 🔴 {@code parameters} 必须是已解析的 JSON 对象而非字符串，否则模型拿到的
     * 函数定义里 parameters 是转义串，调用必然失败。解析责任在适配器。
     *
     * @param pluginIds 待查 plugin.id。🔴 null 或空必须返回空列表，不能退化成查全量
     *                  ——否则没绑插件的 Agent 会拿到全公司工具
     * @return 查不到时返回空列表，不返回 null
     */
    List<PluginToolMeta> listAvailableTools(List<Long> pluginIds);
}