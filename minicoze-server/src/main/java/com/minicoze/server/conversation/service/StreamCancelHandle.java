package com.minicoze.server.conversation.service;

/**
 * 一条进行中的 Python 流的取消句柄。
 *
 * <p>为什么需要它：{@code run()} 内部用 {@code blockLast()} 阻塞执行，没有返回值也没法从外部
 * 打断。而「用户点停止」是另一个 HTTP 线程进来的——拿不到这个句柄就只能干等流自己跑完，
 * 于是出现 trace 已 ABORTED、SSE 却还在继续推 token 的矛盾状态。
 *
 * <p>{@link #cancel()} 必须幂等：客户端断开与用户主动停止可能同时触发，
 * 重复取消是常态而非异常。
 */
public interface StreamCancelHandle {

    /**
     * 断开与 Python 之间的连接，让阻塞中的 {@code blockLast()} 立即返回。
     *
     * <p>调用后流线程会收到 {@code RuntimeException}，由调用方按「已被中断」处理。
     */
    void cancel();

    /** 流是否已被取消。用于区分「用户主动停止」与「上游异常」 */
    boolean isCancelled();

    /** 空句柄：流尚未建立或已结束时的占位，调用 {@link #cancel()} 无任何副作用 */
    StreamCancelHandle NONE = new StreamCancelHandle() {
        @Override
        public void cancel() {
            // 无流可取消
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    };
}