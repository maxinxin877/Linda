package com.minicoze.server.conversation.service;

import java.util.List;

 /**
 * 会话内 seq（消息序号）的唯一分配入口。
 *
 * 🔴 核心 E 内部唯一出口：任何地方要往 message 插带序号的行都必须调本接口，
 * 自己算 seq 会与并发写入撞号。
 *
 * 为什么 seq 至关重要：一次「发送」要写三行（插 user → 插 assistant 占位
 * → 流结束 UPDATE），三步在几百毫秒内完成，而 TIMESTAMP 不写精度导致
 * created_at 极易撞时刻——按它排序会排成 4, 2, 3，对话顺序直接乱掉。
 *
 * ⚠️ 不放 util：它要查库（依赖 MessageMapper）且含并发撞号的业务取舍，
 * 不满足 util「无状态 / 不依赖 Spring 容器 / 不含业务规则」三条判据。
 */
public interface SeqAllocatorService {

     /**
     * 为指定会话分配 count 个连续 seq（从 1 开始，递增）。
     *
     * 🔴 一次调用分配多个，不要循环调单条版本：单条版本每次都重新
     * SELECT MAX(seq)，同一事务内连调两次可能拿到同一个 MAX →
     * 同一次发送的 user 消息与 assistant 占位撞号、顺序颠倒。
     * 本方法只查一次库，分配出 max+1 .. max+count。
     *
     * ⚠️ 跨事务并发仍可能撞号，这是刻意接受的：message 表刻意不加
     * UNIQUE (conversation_id, seq)，撞号只导致两条消息顺序偶尔颠倒，
     * 加唯一约束则会让插入失败、整条对话流崩掉。
     * 取舍：宁可顺序偶尔错，也不能插入失败。等并发写入串行化后再收紧。
     *
     * @return 长度等于 count 的 seq 列表，升序
     */
    List<Integer> nextSeqs(Long conversationId, int count);
}
