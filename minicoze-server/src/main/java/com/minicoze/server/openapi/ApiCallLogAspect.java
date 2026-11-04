package com.minicoze.server.openapi;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.dto.RunRequestDTO;
import com.minicoze.server.openapi.service.ApiCallLogWriter;
import com.minicoze.server.openapi.vo.RunResponseVO;
import com.minicoze.server.security.TraceIdContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Agent 运行的调用日志切面：每笔生意记一行。
 *
 * <p>🔑 <b>同步与异步分工不同，这是本切面唯一需要动脑的地方</b>：
 * <ul>
 *   <li>{@code /run}（返回 Result）：切面<b>自己收尾</b> —— 方法返回时结果已确定，
 *       在 finally 里 finish，成功失败都能记到。</li>
 *   <li>{@code /stream}（返回 SseEmitter）：方法返回时<b>流还没跑完</b>，
 *       切面在这里 finish 会记到「零 token、零耗时」的空壳。
 *       所以切面<b>只落占位行、不收尾</b>，把主键塞进 request attribute，
 *       由 Controller 在 {@code emitter.onCompletion} 里补。
 *       判断依据就是 {@code result instanceof SseEmitter}。</li>
 * </ul>
 *
 * <p>⚠️ 异常必须 <b>原样 rethrow</b>：本切面在 {@code @ControllerAdvice} 内层，
 * 吞掉异常会让 {@code GlobalExceptionHandler} 收不到、客户端拿到 500 而不是约定的业务码。
 */

@Aspect//标记这是apo切面类
@Component
public class ApiCallLogAspect {
    public static final Logger log = LoggerFactory.getLogger(ApiCallLogAspect.class);

    //占位行主键在request上的属性名，/stream靠它把id传给controller
    public static final String ATTR_LOG_ID = ApiCallLogAspect.class.getName() + ".logId";

    /**
     * 上游 traceId 在 request 上的属性名。
     *
     * <p>controller 收到上游 {@code start} 帧后写进来，切面收尾时读出落库 ——
     * 不能在这里自己解析帧，切面拿不到帧。
     */
    public static final String ATTR_UPSTREAM_TRACE_ID = ApiCallLogAspect.class.getName() + ".upstreamTraceId";
    private final ApiCallLogWriter apiCallLogWriter;
    private final ObjectMapper objectMapper;

    public ApiCallLogAspect(ApiCallLogWriter apiCallLogWriter, ObjectMapper objectMapper) {
        this.apiCallLogWriter = apiCallLogWriter;
        this.objectMapper = objectMapper;
    }


    //只拦截下面两个接口
    @Around("execution(* com.minicoze.server.openapi.controller.AgentRunController.run(..)) "
            + "|| execution(* com.minicoze.server.openapi.controller.AgentRunController.stream(..))")
    public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
        //ProceedingJoinPoint joinPoint：连接点，代表被拦截的接口方法

        //RequestContextHolder：在web线程里面拿到当前这次http请求的request、response
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = attrs == null ? null : attrs.getRequest();
        HttpServletResponse response = attrs == null ? null : attrs.getResponse();

        //当前时间戳
        long startMs = System.currentTimeMillis();

        //从方法参数里面取agentId与请求体快照，避免再包装request缓存流
        String requestBody = null;
        Long agentId = null;

        //joinPoint.getArgs()拿到controller方法的所有入参
        //如果参数是前端传来的请求体，就转为字符串存起来，作为请求快照，以后方便排查问题看用户发了什么
        //如果参数是字符串，就尝试转为long类型的agentid，失败就返回null，不报错
        for (Object arg : joinPoint.getArgs()) {

            if (arg instanceof RunRequestDTO) {
                requestBody = toJson(arg);
            } else if (arg instanceof String s && agentId == null) {
                agentId = parseOrNull(s);
            }
        }
        //生成占位日志
        Long logId = apiCallLogWriter.begin(new ApiCallLogWriter.Begin(
                TraceIdContext.get(),
                ApiKeyContext.currentApiKeyId(),
                ApiKeyContext.currentUserId(),
                agentId,
                request == null ? null : request.getRequestURI(),
                request == null ? null : request.getMethod(),
                requestBody,
                request == null ? null : request.getRemoteAddr(),
                request == null ? null : request.getHeader("User-Agent")
        ));
        if (request != null && logId != null) {
            request.setAttribute(ATTR_LOG_ID, logId);//只有stream接口会用到
        }

        Object result = null;
        Throwable failure = null;
        try {
            result = joinPoint.proceed();//真正执行controller业务里的代码的返回结果
            return result;
        } catch (Throwable ex) {
            failure = ex;
            throw ex;
        } finally {
            //同步接口，补全日志回填：http状态码、接口返回值、耗时、错误码
            if (!(result instanceof SseEmitter)) {
                // /run 的 token 用量在 done 帧里，已被聚合器收进 RunResponseVO.usage
                RunResponseVO.UsageVO usage = usageOf(result);

                // 🔴 有异常时不能用 response.getStatus()：此刻 @ExceptionHandler 还没跑，
                //    状态码仍是默认 200，会和 error_code 自相矛盾（如 200 + 50201）。
                Integer status = response == null ? null : response.getStatus();
                Integer fromError = httpStatusOf(failure);
                if (fromError != null) {
                    status = fromError;
                }

                apiCallLogWriter.finish(logId, new ApiCallLogWriter.Finish(
                        status,
                        toJson(result),
                        usage == null ? null : usage.promptTokens(),
                        usage == null ? null : usage.completionTokens(),
                        usage == null ? null : usage.totalTokens(),
                        (int) (System.currentTimeMillis() - startMs),
                        errorCodeOf(failure),
                        upstreamTraceIdOf(request)
                ));
            }
        }
    }

    /**
     * 从 /run 的返回值里取 token 用量。
     *
     * <p>取不到就返回 null —— 流式路径是纯透传、不解析 done 帧，本来就没有这份数据，
     * 留给二期计费时再补。
     */
    private RunResponseVO.UsageVO usageOf(Object result) {
        if (result instanceof Result<?> envelope && envelope.getData() instanceof RunResponseVO vo) {
            return vo.usage();
        }
        return null;
    }

    private String errorCodeOf(Throwable failure) {
        if (failure instanceof BusinessException be) {
            return String.valueOf(be.getCode());
        }
        return failure == null ? null : "50000";
    }

    /**
     * 异常对应的 HTTP 状态码。业务异常以错误码声明为准（如 UPSTREAM_ERROR=502），
     * 其它异常一律 500 —— 同样不能读 {@code response.getStatus()}，此时它还是 200。
     *
     * @return 无异常时返回 null，表示沿用响应上的真实状态码
     */
    private Integer httpStatusOf(Throwable failure) {
        if (failure == null) {
            return null;
        }
        if (failure instanceof BusinessException be && be.getErrorCode() != null) {
            return be.getErrorCode().getHttpStatus();
        }
        return 500;
    }

    /**
     * 上游 traceId 由 controller 在收到 {@code start} 帧时写入 request 属性，这里只负责读。
     */
    private String upstreamTraceIdOf(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object value = request.getAttribute(ATTR_UPSTREAM_TRACE_ID);
        return value == null ? null : String.valueOf(value);
    }

    private Long parseOrNull(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            log.debug("[call-log] snapshot serialize failed, msg={}", ex.getMessage());
            return null;
        }
    }

}
