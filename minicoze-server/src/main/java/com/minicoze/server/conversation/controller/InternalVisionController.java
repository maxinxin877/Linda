package com.minicoze.server.conversation.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.entity.MessageEntity;
import com.minicoze.server.conversation.mapper.ConversationMapper;
import com.minicoze.server.conversation.mapper.MessageMapper;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.AttachmentVisionService;
import com.minicoze.server.conversation.vo.VisionDescribeVO;
import com.minicoze.server.security.TraceIdContext;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 视觉理解的内部通道，供 Python 侧的 vision__describe_image 工具调用。
 *
 * <p>为什么由 Java 干实事而不是 Python 直接调视觉模型：
 * 图片在 OSS（私有桶）、视觉凭据在 model_config、归属校验靠基础 B 的
 * FileService —— 这三样都在 Java 侧。Python 只做薄壳转发，
 * 避免把凭据和私有桶访问能力复制到第二个服务里。
 *
 * <p>安全上的一条硬约束：<b>请求体里没有 fileId，也没有 userId</b>。
 * 图片范围由 messageId 反查，身份由 message → conversation 反查。
 * 若允许调用方传 fileId，用户消息里写个数字就能当成 fileId 指过来，
 * 配合越权 id 就能读到别人的图 —— 典型的提示注入路径。
 */
@Tag(name = "内部-视觉理解")
@RestController
@RequestMapping("/internal/vision")
public class InternalVisionController {

    private static final Logger log = LoggerFactory.getLogger(InternalVisionController.class);

    private final MessageMapper messageMapper;
    private final ConversationMapper conversationMapper;
    private final AgentInfoProvider agentInfoProvider;
    private final AttachmentVisionService attachmentVisionService;

    public InternalVisionController(MessageMapper messageMapper,
                                    ConversationMapper conversationMapper,
                                    AgentInfoProvider agentInfoProvider,
                                    AttachmentVisionService attachmentVisionService) {
        this.messageMapper = messageMapper;
        this.conversationMapper = conversationMapper;
        this.agentInfoProvider = agentInfoProvider;
        this.attachmentVisionService = attachmentVisionService;
    }

    /**
     * 内部请求体。
     *
     * @param messageId  本轮用户消息 id —— 图片范围由它决定，调用方不能指定文件
     * @param question   针对图片的具体问题
     * @param imageIndex 第几张图，从 1 开始；null 表示全部
     */
    public record DescribeRequest(Long messageId, String question, Integer imageIndex) {
    }

    @Operation(summary = "按问题描述本轮图片（内部通道，X-Service-Token 鉴权）")
    @PostMapping("/describe")
    public Result<VisionDescribeVO> describe(@RequestBody DescribeRequest request) {
        String traceId = TraceIdContext.get();
        if (request == null || request.messageId() == null) {
            return Result.success(VisionDescribeVO.unavailable("缺少 messageId，无法定位本轮图片"));
        }

        MessageEntity message = messageMapper.selectById(request.messageId());
        if (message == null || message.getConversationId() == null) {
            return Result.success(VisionDescribeVO.unavailable("本轮消息不存在，无法读取图片"));
        }

        ConversationEntity conversation =
                conversationMapper.selectById(message.getConversationId());
        if (conversation == null) {
            return Result.success(VisionDescribeVO.unavailable("会话不存在，无法读取图片"));
        }

        // 视觉模型配置按「消息所属的 Agent 版本」取，而不是用调用方传来的值：
        // 传进来的 configId 可以被伪造，会变成「拿别人的视觉配额刷自己的图」
        AgentInfo agentInfo = agentInfoProvider.find(
                conversation.getAgentId(), Boolean.TRUE.equals(conversation.getIsPreview()));
        Long visionConfigId = agentInfo == null ? null : agentInfo.visionConfigIdAsLong();
        if (visionConfigId == null) {
            return Result.success(VisionDescribeVO.unavailable(
                    "当前 Agent 未配置视觉模型，无法查看图片内容"));
        }

        if (attachmentVisionService.countImages(request.messageId()) == 0) {
            return Result.success(VisionDescribeVO.unavailable(
                    "本轮消息里没有图片附件"));
        }

        String text = attachmentVisionService.describeImages(
                request.messageId(), visionConfigId, conversation.getUserId(),
                traceId, request.question(), request.imageIndex());
        if (text == null || text.isBlank()) {
            return Result.success(VisionDescribeVO.unavailable(
                    "图片理解失败（可能是图片过大、格式不支持或视觉服务暂时不可用）"));
        }
        log.info("[vision] 工具调用完成 messageId={} traceId={}", request.messageId(), traceId);
        return Result.success(VisionDescribeVO.ok(text));
    }
}