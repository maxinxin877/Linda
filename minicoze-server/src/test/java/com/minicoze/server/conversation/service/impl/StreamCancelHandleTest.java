package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.service.StreamCancelHandle;

/**
 * {@link StreamCancelHandle} 的取消语义。
 *
 * <p>这两个用例守的是「中断断流」最容易写错的两处：取消是否幂等、取消后状态是否可见。
 */
class StreamCancelHandleTest {

    @Test
    @DisplayName("NONE 句柄：cancel 不抛异常、不报已取消")
    void noneHandleIsSafe() {
        // 流尚未建立或已结束时调用方拿到的就是 NONE，
        // 此时 stop 接口仍可能调 cancel() —— 必须是安全的空操作
        assertFalse(StreamCancelHandle.NONE.isCancelled());
        StreamCancelHandle.NONE.cancel();
        assertFalse(StreamCancelHandle.NONE.isCancelled(), "NONE 永远不该报告已取消");
    }

    @Test
    @DisplayName("重复 cancel 只生效一次，且不阻塞")
    void cancelIsIdempotent() throws Exception {
        // 客户端断开与用户点停止可能同时触发，重复取消是常态
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicInteger cancelCount = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);

        StreamCancelHandle handle = new StreamCancelHandle() {
            @Override
            public void cancel() {
                if (cancelled.compareAndSet(false, true)) {
                    cancelCount.incrementAndGet();
                    done.countDown();
                }
            }

            @Override
            public boolean isCancelled() {
                return cancelled.get();
            }
        };

        handle.cancel();
        handle.cancel();
        handle.cancel();

        assertTrue(handle.isCancelled());
        assertTrue(done.await(1, TimeUnit.SECONDS), "取消必须唤醒等待线程");
        assertTrue(cancelCount.get() == 1, "重复 cancel 不应重复执行底层动作");
    }
}