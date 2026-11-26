package com.minicoze.server.workflow.service.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 中止请求登记表：接口线程写、引擎线程读，把「用户点了中止」这件事传到正在跑的那次运行。
 *
 * 为什么用内存表而不是数据库列：
 * - 引擎在节点之间检查，必须是一次内存读，查库会把每个节点都变成一次 IO；
 * - 中止是「尽力而为」的操作，进程重启后正在跑的运行本来就会被
 *   WorkflowRunStaleReclaimJob 收成 failed，登记表丢了不影响正确性。
 *
 * 已知边界：多实例部署时，中止请求只落在收到该 HTTP 请求的那个实例上。
 * 演示与当前部署都是单实例；真要多实例，把这里换成 Redis 的 SETNX 即可，
 * 引擎侧的调用点不用动。
 *
 * 为什么带过期：运行结束后引擎不会回调这里（同步、异常、线程被中断都会走到不同出口），
 * 于是登记表里会留下已经结束的 runId。读取时顺手清掉一小时前的记录，
 * 避免长跑实例上无限增长；同一个 runId 不会被二次执行，残留本身也无害。
 */
@Component
public class WorkflowRunCancellationRegistry {

    private static final Logger log = LoggerFactory.getLogger(WorkflowRunCancellationRegistry.class);

    /** 登记超过这个时长就当它已经失效：一次运行不可能合法地跑一小时以上（有 runTimeoutMs 兜底） */
    private static final long EXPIRE_MS = 60L * 60L * 1000L;

    private final Map<Long, Long> requestedAt = new ConcurrentHashMap<>();

    /**
     * 登记一次中止请求。重复调用无副作用。
     */
    public void request(Long runId) {
        if (runId == null) {
            return;
        }
        requestedAt.put(runId, System.currentTimeMillis());
        log.info("收到工作流中止请求 runId={} 待处理数={}", runId, requestedAt.size());
    }

    /**
     * 引擎在节点之间调用：这次运行被要求中止了吗。
     */
    public boolean isRequested(Long runId) {
        if (runId == null) {
            return false;
        }
        Long at = requestedAt.get(runId);
        if (at == null) {
            return false;
        }
        if (System.currentTimeMillis() - at > EXPIRE_MS) {
            requestedAt.remove(runId);
            return false;
        }
        return true;
    }

    /**
     * 运行收尾或闸门消费时清掉登记，让同一个 runId 的残留不参与后续判断。
     */
    public void clear(Long runId) {
        if (runId != null) {
            requestedAt.remove(runId);
        }
    }
}
