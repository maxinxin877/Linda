package com.minicoze.server.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 接入配置。
 *
 * 引入 Redis 的唯一目的是**跨实例共享状态**：限流计数、token 配额这类东西放进程内存，
 * 单机能跑，一旦部署多个实例就各算各的 —— 32 个实例等于把限流放宽 32 倍。
 *
 * 启动策略是**不 fail-fast**：
 * - Redis 是增强设施，不是对话链路的必需依赖。它挂了应该是「限流退回单机内存」，
 *   而不是「整个应用起不来 / 对话全部不可用」
 * - 连接失败只记一条 WARN，由业务侧通过 {@link RedisAvailability} 判断走哪条路径
 *
 * 这与项目里 AGENT_INTERNAL_TOKEN 缺失即 fail-fast 是相反的取舍，原因不同：
 * 那个是认证路径缺失等于对全网敞开，这个是降级后功能仍正确（只是多实例下不精确）。
 *
 * 为什么不在这里 setEnableDefaultSerializer：StringRedisTemplate 本身就是 String 序列化，
 * 引入 RedisTemplate 泛型序列化反而会让 key 带上类名前缀（\xac\xed 开头），
 * redis-cli 里看到的全是乱码，排障困难。
 */
@Configuration
public class RedisConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisConfig.class);

    /**
     * 字符串模板，业务侧统一用它读写计数。
     *
     * 不用 RedisTemplate<Object,Object>：限流/配额这类场景只存计数与短字符串，
     * String 模板足够，且 key 在 redis-cli 里可读。
     */
    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory factory) {
        return new StringRedisTemplate(factory);
    }

    /**
     * Redis 可用性探测。
     *
     * 每次调用都真正 ping 一次会多一次网络往返，所以只在**启动时**探一次并缓存结果，
     * 之后业务侧直接读这个开关。运行中 Redis 挂掉的处理放在业务侧的超时与 catch 里
     * ——那部分必须按「每次调用都可能失败」来写，不能依赖启动时的判断。
     */
    @Bean
    public RedisAvailability redisAvailability(
            RedisConnectionFactory factory,
            @Value("${spring.redis.enabled:true}") boolean enabled) {
        if (!enabled) {
            log.info("[redis] 已通过 spring.redis.enabled=false 显式关闭，将全程使用内存实现");
            return new RedisAvailability(false, "配置显式关闭");
        }
        try {
            // 用 factory 直接拿连接做 PING：比建 template 再调更轻，
            // 且能真实反映「网络 + 认证」是否通
            String pong = factory.getConnection().ping();
            log.info("[redis] 连接成功 pong={}", pong);
            return new RedisAvailability(true, "ok");
        } catch (Exception ex) {
            /*
              不抛异常是本次设计的核心：抛出去会让整个 Spring 上下文启动失败。

              常见原因（按实测频率）：容器没起、端口不通、密码不对、host 写错。
              日志里给出足够信息，但不要让运维误以为是「应用坏了」。
            */
            log.warn("[redis] 连接失败，将降级为进程内存实现（多实例下限流不精确）"
                    + " reason={}", ex.getMessage());
            return new RedisAvailability(false, String.valueOf(ex.getMessage()));
        }
    }

    /**
     * Redis 可用性快照。
     *
     * record 而不是可变 Bean：启动探一次就定，之后不做运行时翻转。
     * 运行时抖动由调用方自己的 try/catch 兜底，那才是它该处理的事。
     *
     * @param available 启动时探测是否连通
     * @param reason    不可用的原因，仅用于日志与健康检查展示
     */
    public record RedisAvailability(boolean available, String reason) {
    }
}
