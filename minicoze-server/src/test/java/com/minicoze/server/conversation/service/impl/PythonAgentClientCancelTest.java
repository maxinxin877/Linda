package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.minicoze.server.conversation.service.StreamCancelHandle;

/**
 * {@link PythonAgentClientServiceImpl} 的取消注册表。
 *
 * <p>被测的是「按 traceId 找到并打断正在进行的流」这件事。它是中断断流的关键：
 * {@code run()} 阻塞期间，stop 线程只能靠这张表定位到那条流。
 */
class PythonAgentClientCancelTest {

    @Test
    @DisplayName("cancelByTraceId：null / 空串 / 未知 traceId 都安全返回 false")
    void cancelUnknownTraceIsSafe() {
        // 这几种都会真实发生：stop 请求可能带空 traceId（校验前），
        // 或者流在自己跑完后 stop 才到（表里已无该 traceId）
        PythonAgentClientServiceImpl svc = newService();
        assertFalse(svc.cancelByTraceId(null));
        assertFalse(svc.cancelByTraceId(""));
        assertFalse(svc.cancelByTraceId("   "));
        assertFalse(svc.cancelByTraceId("trace-not-exist"));
    }

    @Test
    @DisplayName("cancelByTraceId：命中时取消句柄，取消后 isCancelled 为 true")
    void cancelHitsRegisteredHandle() throws Exception {
        PythonAgentClientServiceImpl svc = newService();
        RecordingHandle handle = new RecordingHandle();
        registry(svc).put("trace-1", handle);

        assertTrue(svc.cancelByTraceId("trace-1"));
        assertTrue(handle.cancelled, "命中后必须真正取消底层流");
        assertTrue(svc.cancelByTraceId("trace-1"), "重复取消仍应报命中（句柄还在表里）");
    }

    @Test
    @DisplayName("unregister 带值移除：不会误删同 traceId 的后一条流")
    void unregisterDoesNotRemoveNewerHandle() throws Exception {
        // 重试场景：同一 traceId 的旧流收尾时，新流已注册。
        // 若无脑 remove(traceId)，会把新流的句柄删掉 → 之后 stop 再也打不断它
        PythonAgentClientServiceImpl svc = newService();
        RecordingHandle oldHandle = new RecordingHandle();
        RecordingHandle newHandle = new RecordingHandle();
        Map<String, StreamCancelHandle> reg = registry(svc);
        reg.put("trace-2", newHandle);

        // 模拟旧流 finally 里 unregister（带值移除，值不匹配 → 不删）
        java.lang.reflect.Method m = PythonAgentClientServiceImpl.class
                .getDeclaredMethod("unregister", String.class, StreamCancelHandle.class);
        m.setAccessible(true);
        m.invoke(svc, "trace-2", oldHandle);

        assertTrue(svc.cancelByTraceId("trace-2"), "新流的句柄不能被旧流收尾时删掉");
        assertTrue(newHandle.cancelled);
        assertFalse(oldHandle.cancelled, "被移除的应是旧句柄，而不是误清整条记录");
    }

    /** 构造被测对象：webClient / objectMapper 不参与取消逻辑，可为 null */
    private PythonAgentClientServiceImpl newService() {
        return new PythonAgentClientServiceImpl(null, null, 50_000);
    }

    @Test
    @DisplayName("帧数上限兜底：配置成 0 或负数时回落到默认值，不能变成「一帧就断」")
    void maxEventsFallsBackWhenMisconfigured() throws Exception {
        // 配置写成 0 会让第 1 帧就超限，把正常对话全部掐断——
        // 这类「配错了反而更糟」的默认值必须兜住
        assertTrue(maxEvents(new PythonAgentClientServiceImpl(null, null, 0)) > 0);
        assertTrue(maxEvents(new PythonAgentClientServiceImpl(null, null, -1)) > 0);
        assertTrue(maxEvents(new PythonAgentClientServiceImpl(null, null, 123)) == 123);
    }

    private int maxEvents(PythonAgentClientServiceImpl svc) throws Exception {
        Field f = PythonAgentClientServiceImpl.class.getDeclaredField("maxStreamEvents");
        f.setAccessible(true);
        return (int) f.get(svc);
    }

    @SuppressWarnings("unchecked")
    private Map<String, StreamCancelHandle> registry(PythonAgentClientServiceImpl svc) throws Exception {
        Field f = PythonAgentClientServiceImpl.class.getDeclaredField("inflight");
        f.setAccessible(true);
        Map<String, StreamCancelHandle> m = (Map<String, StreamCancelHandle>) f.get(svc);
        // 反射拿到的就是实例里那张表；断言它确实存在且是并发安全实现
        assertTrue(m instanceof ConcurrentHashMap, "注册表必须是并发安全实现");
        return m;
    }

    /** 只记录「被取消过」的最小句柄 */
    private static final class RecordingHandle implements StreamCancelHandle {
        private volatile boolean cancelled;

        @Override
        public void cancel() {
            this.cancelled = true;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }
}