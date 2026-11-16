package com.minicoze.server.conversation.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;

/**
 * message_attachment 数据访问（核心 E）。禁止被其他模块直接引用。
 *
 * 本表是流水表，无 deleted_at，所有 SQL 都不应出现该条件。
 */
@Mapper
public interface MessageAttachmentMapper extends BaseMapper<MessageAttachmentEntity> {

    /**
     * 取一条消息的全部附件，按上传顺序（id 升序）。
     *
     * 渲染历史消息、以及组装上下文时都用它。用 id 排序而不是 created_at：
     * 同一条消息的多个附件必然在同一毫秒内插入，created_at 撞时钟分辨率后
     * 相对顺序不稳定，会让「图1、图2」的编号在两次查询间跳变。
     */
    @Select("""
            SELECT * FROM message_attachment
            WHERE message_id = #{messageId}
            ORDER BY id ASC
            """)
    List<MessageAttachmentEntity> selectByMessageId(@Param("messageId") Long messageId);

    /**
     * 批量取多条消息的附件。
     *
     * 避免 N+1：渲染一页历史消息时，逐条查附件会把一次查询变成几十次。
     * 调用方（ChatController 组装上下文）一次传入本轮所有消息 id。
     */
    @Select("""
            <script>
            SELECT * FROM message_attachment
            WHERE message_id IN
            <foreach item="id" collection="messageIds" open="(" separator="," close=")">
                #{id}
            </foreach>
            ORDER BY message_id ASC, id ASC
            </script>
            """)
    List<MessageAttachmentEntity> selectByMessageIds(@Param("messageIds") List<Long> messageIds);

    /**
     * 某个文件被哪些消息引用。
     *
     * 删除文件前用它判断是否有悬空引用：删了文件但消息里还挂着附件记录，
     * 用户点开历史消息会看到一张裂图，且无从解释。
     */
    @Select("""
            SELECT * FROM message_attachment
            WHERE file_id = #{fileId}
            """)
    List<MessageAttachmentEntity> selectByFileId(@Param("fileId") Long fileId);

    /**
     * 整条消息的附件一起删。
     *
     * 只供会话彻底清理（purge）调用 —— 正常对话流程不会删附件。
     */
    @Delete("""
            DELETE FROM message_attachment
            WHERE message_id = #{messageId}
            """)
    int deleteByMessageId(@Param("messageId") Long messageId);
}
