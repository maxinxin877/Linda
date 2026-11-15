package com.minicoze.server.conversation.entity;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 会话表（9 字段）。
 *
 * 三态而非两态：ACTIVE（{@code deleted_at IS NULL}）/ DELETED（非空）/ 行不存在。
 * 不设独立 status 列——两列表达同一状态必然出现不一致。
 *
 * 手工 getter/setter（团队禁用 Lombok）。主键雪花 ID 由应用层生成，{@code IdType.INPUT}。
 */
@TableName("conversation")
public class ConversationEntity {

    /** 雪花 ID */
    @TableId(type = IdType.INPUT)
    private Long id;

    /** 逻辑关联核心 A agent.id */
    private Long agentId;

    /** 逻辑关联基础 A user.id。所有查询都必须带此条件，否则越权 */
    private Long userId;

    /** 会话标题。新会话先用「首句前 30 字」兜底，随后异步改写为语义化标题 */
    private String title;

    /** 预览态：临时试聊，不进会话列表 */
    private Boolean isPreview;

    private LocalDateTime createdAt;

    /** 每次对话结束由核心 E 显式刷新，不是 DB 触发器 */
    private LocalDateTime updatedAt;

    /** 最近一次链路 id，指向 agent_trace.trace_id */
    private String lastTraceId;

    /** 软删标记；null = 活跃 */
    private LocalDateTime deletedAt;

    /** 执行删除的用户 id，回收站展示与审计用 */
    private Long deletedBy;

    /** 判定到期、进入清理候选的时间；null = 未进入候选。满缓冲期后才真正删除 */
    private LocalDateTime purgeScheduledAt;

    /**
     * 归档时间（V2.4.2）；null = 未归档。
     *
     * 与 deletedAt 是两件事，刻意分开：归档是「还留着但先收起来」，
     * 回收站是「不要了」。此前两者共用 deletedAt，导致归档的会话直接出现在回收站里。
     */
    private LocalDateTime archivedAt;

    /**
     * 早期对话的压缩摘要（V2.4.1）。为 null 表示从未压缩过。
     *
     * 与 summaryUntilSeq 配套：组装上下文时 seq <= summaryUntilSeq 的部分
     * 由这段摘要代替，避免长对话把用户早先交代的关键约束静默丢弃。
     */
    private String summary;

    /** 摘要覆盖到 message.seq（含）。用 seq 而不是条数：seq 单调递增且不受删除影响 */
    private Integer summaryUntilSeq;

    /** 最近一次压缩的时间 */
    private LocalDateTime summaryAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAgentId() {
        return agentId;
    }

    public void setAgentId(Long agentId) {
        this.agentId = agentId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Boolean getIsPreview() {
        return isPreview;
    }

    public void setIsPreview(Boolean isPreview) {
        this.isPreview = isPreview;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getLastTraceId() {
        return lastTraceId;
    }

    public void setLastTraceId(String lastTraceId) {
        this.lastTraceId = lastTraceId;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public Long getDeletedBy() {
        return deletedBy;
    }

    public void setDeletedBy(Long deletedBy) {
        this.deletedBy = deletedBy;
    }

    public LocalDateTime getPurgeScheduledAt() {
        return purgeScheduledAt;
    }

    public void setPurgeScheduledAt(LocalDateTime purgeScheduledAt) {
        this.purgeScheduledAt = purgeScheduledAt;
    }

    public LocalDateTime getArchivedAt() {
        return archivedAt;
    }

    public void setArchivedAt(LocalDateTime archivedAt) {
        this.archivedAt = archivedAt;
    }

    /** 是否已归档 */
    public boolean isArchived() {
        return archivedAt != null;
    }

    /** 是否处于预览态；null 按false 处理 */
    public boolean isPreviewFlag() {
        return Boolean.TRUE.equals(isPreview);
    }

    /** 是否已软删 */
    public boolean isDeleted() {
        return deletedAt != null;
    }

    /**
     * 早期对话的压缩摘要。为 null 表示从未压缩过。
     *
     * 与 {@link #summaryUntilSeq} 配套使用：组装上下文时，
     * seq <= summaryUntilSeq 的消息由这段摘要代替。
     */
    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    /**
     * 摘要覆盖到 message.seq（含）。
     *
     * 用 seq 而不是消息条数：seq 是会话内单调递增且不受删除影响的稳定序号
     * （见 MessageService.nextSeqs），拿它做边界不会被后续插入打乱。
     */
    public Integer getSummaryUntilSeq() {
        return summaryUntilSeq;
    }

    public void setSummaryUntilSeq(Integer summaryUntilSeq) {
        this.summaryUntilSeq = summaryUntilSeq;
    }

    /** 最近一次压缩的时间，用于排查「摘要什么时候生成的」 */
    public LocalDateTime getSummaryAt() {
        return summaryAt;
    }

    public void setSummaryAt(LocalDateTime summaryAt) {
        this.summaryAt = summaryAt;
    }
}