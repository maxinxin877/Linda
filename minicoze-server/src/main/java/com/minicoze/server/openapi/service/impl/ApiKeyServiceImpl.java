package com.minicoze.server.openapi.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.openapi.dto.CreateApiKeyRequestDTO;
import com.minicoze.server.openapi.dto.PageRequestDTO;
import com.minicoze.server.openapi.dto.UpdateApiKeyRequestDTO;
import com.minicoze.server.openapi.entity.ApiKey;
import com.minicoze.server.openapi.entity.ApiKeyScope;
import com.minicoze.server.openapi.mapper.ApiKeyMapper;
import com.minicoze.server.openapi.service.ApiKeyService;
import com.minicoze.server.openapi.util.ApiKeyUtil;
import com.minicoze.server.openapi.vo.ApiKeyVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.openapi.vo.RotateResponseVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class ApiKeyServiceImpl implements ApiKeyService {

    //幂等键列宽：api_key.idempotency_key VARCHAR(64)
    private static final int IDEMPOTENCY_KEY_MAX = 64;

    //启用状态
    private static final String STATUS_ACTIVE = "active";

    //已撤销状态（不可逆）
    private static final String STATUS_REVOKED = "revoked";

    //智能体已发布状态（绑定智能体时只允许绑已发布的）
    private static final String AGENT_STATUS_PUBLISHED = "PUBLISHED";
    private static final Logger log = LoggerFactory.getLogger(ApiKeyServiceImpl.class);

    private final ApiKeyMapper apiKeyMapper;
    private final ApiKeyUtil apiKeyUtil;

    /**
     * 绑定智能体时校验归属与发布状态用。
     *
     * <p>不加校验的后果：用户能绑一个别人的智能体，Key 建得出来，
     * 但每次调用都会被上游按 userId 拦成 403 —— 报错时机太晚，用户会以为是 bug。
     */
    private final AgentMapper agentMapper;


    public ApiKeyServiceImpl(ApiKeyMapper apiKeyMapper, ApiKeyUtil apiKeyUtil, AgentMapper agentMapper) {
        this.apiKeyUtil = apiKeyUtil;
        this.apiKeyMapper = apiKeyMapper;
        this.agentMapper = agentMapper;
    }

    @Override
    public PageResponseVO<ApiKeyVO> list(Long userId, PageRequestDTO pageReq) {
        //1.构建分页对象，传入当前页，每页条数
        Page<ApiKey> page = new Page<>(pageReq.getPage(), pageReq.getPageSize());

        //2.mp分页查询，只查当前用户的apikey
        apiKeyMapper.selectPage(page, new LambdaQueryWrapper<ApiKey>()
                .eq(ApiKey::getUserId, userId)
                // 撤销即删除：列表不再返回已撤销的 Key。
                // 行本身保留（api_call_log 引用了 key_id，物理删除会让历史账本失去归属），
                // 但界面上按删除处理，需要追溯时走详情接口按 id 查。
                .ne(ApiKey::getStatus, STATUS_REVOKED)
                //按创建时间倒序，再按id倒序兜底
                .orderByDesc(ApiKey::getCreatedAt)
                .orderByDesc(ApiKey::getId));

        //3.初始化vo集合，循环entity转vo
        List<ApiKeyVO> voList = new ArrayList<>(page.getRecords().size());
        for (ApiKey record : page.getRecords()) {
            voList.add(toVO(record));
        }

        //4.一条封装分页返回对象
        return new PageResponseVO<>(voList, page.getTotal(), pageReq.getPage(), pageReq.getPageSize());
    }


    //创建key
    @Override
    public ApiKeyVO create(Long userId, CreateApiKeyRequestDTO dto, String idempotencyKey) {
        String idemKey = normalizeIdempotency(idempotencyKey);

        // 绑定智能体先校验：绑错要在建 Key 时就报错，而不是等到调用时 403
        validateAgentBinding(userId, dto.agentId());

        //1.快路径：非并发的重放，一次查询就命中，不打异常
        if (idemKey != null) {
            ApiKey existed = selectByIdempotencyKey(userId, idemKey);
            if (existed != null) {
                boolean within24h = existed.getCreatedAt() != null
                        && existed.getCreatedAt().isAfter(LocalDateTime.now().minusHours(24));
                if (within24h) {
                    //命中幂等：回吐首次记录，secret 必为 null（库里只有哈希，算不回明文）
                    return toVO(existed);
                }
                //超过 24h：释放旧键，否则重新创建永远撞唯一索引
                apiKeyMapper.update(null, new LambdaUpdateWrapper<ApiKey>()
                        .eq(ApiKey::getId, existed.getId())
                        .set(ApiKey::getIdempotencyKey, null));
            }
        }

        //2.生成明文
        String secret = apiKeyUtil.generateSecret();

        //3.组装实体：存哈希+前缀，明文不入库
        ApiKey entity = new ApiKey();
        entity.setUserId(userId);
        entity.setName(dto.name() == null ? null : dto.name().trim());
        entity.setKeyHash(apiKeyUtil.hash(secret));
        entity.setKeyPrefix(apiKeyUtil.prefixOf(secret));

        //传null时不在这里填默认值，让ddl的默认10 1000兜底
        entity.setQpsLimit(dto.qpsLimit());
        entity.setDailyLimit(dto.dailyLimit());
        entity.setStatus(STATUS_ACTIVE);
        entity.setIdempotencyKey(idemKey);
        // 授权范围：绑了智能体就只允许调它，没绑就是不限（scope.agents = ["*"]）
        entity.setScope(dto.agentId() == null
                ? ApiKeyScope.anyAgent()
                : ApiKeyScope.ofAgent(String.valueOf(dto.agentId())));

        //4.时间手动填
        LocalDateTime now = LocalDateTime.now();
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        //5.插入（ 本方法绝对不能加 @Transactional：PG 唯一索引冲突后事务进入 aborted 状态，
        //   同一事务里再 SELECT 会报 "current transaction is aborted"）
        try {
            apiKeyMapper.insert(entity);
        } catch (DuplicateKeyException e) {
            //并发兜底：两个请求都过了快路径，只有一个能插进来
            ApiKey existed = idemKey == null ? null : selectByIdempotencyKey(userId, idemKey);
            if (existed == null) {
                //幂等键为空时冲突只可能来自 key_hash（32 位随机，概率极低）
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "创建api key 失败");
            }
            return toVO(existed);
        }

        //6.首次创建成功，返回明文（唯一一次）
        return toVO(entity, secret);
    }


    @Override
    public ApiKeyVO detail(Long userId, Long id) {
        return toVO(requireOwned(userId, id));
    }


    /*
    改名/配额
    只更新非null字段
     */
    @Override
    public ApiKeyVO update(Long userId, Long id, UpdateApiKeyRequestDTO dto) {
        ApiKey key = requireOwned(userId, id);
        if (dto.name() != null && !dto.name().isBlank()) {
            key.setName(dto.name().trim());
        }
        if (dto.qpsLimit() != null) {
            key.setQpsLimit(dto.qpsLimit());
        }
        if (dto.dailyLimit() != null) {
            key.setDailyLimit(dto.dailyLimit());
        }
        // 改绑智能体：传了就改，不传保持原样（PATCH 语义）
        if (dto.agentId() != null) {
            validateAgentBinding(userId, dto.agentId());
            key.setScope(ApiKeyScope.ofAgent(String.valueOf(dto.agentId())));
        }
        key.setUpdatedAt(LocalDateTime.now());
        apiKeyMapper.updateById(key);
        return toVO(key);
    }

    /*
    状态已经是revoked的直接返回，不报错
   如果前端点两次都收到409报错，会以为第一次没成功
     */
    @Override
    public void revoke(Long userId, Long id) {
        ApiKey key = requireOwned(userId, id);
        if (STATUS_REVOKED.equals(key.getStatus())) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        key.setStatus(STATUS_REVOKED);//更新状态
        key.setRevokedAt(now);//撤销时间
        key.setUpdatedAt(now);//更新时间
        apiKeyMapper.updateById(key);
        // 审计留痕：架构文档 §8 要求 rotate / revoke 都记录（操作人、时间、对象）。
        // 一期只写应用日志、不落库，与 rotate 保持同一口径。
        log.info("[api-key] revoke userId={} keyId={} prefix={} revokedAt={}",
                userId, id, key.getKeyPrefix(), now);
    }

    /*
    轮换：生成新明文覆盖哈希与前缀
    不写状态和撤销
    已经撤销的不允许轮换
     */
    @Override
    public RotateResponseVO rotate(Long userId, Long id, String reason) {
        ApiKey key = requireOwned(userId, id);
        if (STATUS_REVOKED.equals(key.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "api key已经撤销，无法轮换");
        }
        String secret = apiKeyUtil.generateSecret();
        key.setKeyHash(apiKeyUtil.hash(secret));
        key.setKeyPrefix(apiKeyUtil.prefixOf(secret));
        key.setUpdatedAt(LocalDateTime.now());
        apiKeyMapper.updateById(key);
        //reason只进入应用日志，不落库
        log.info("[api-key] rotate userId={} keyId={} reason={}", userId, id, reason);
        return new RotateResponseVO(
                String.valueOf(key.getId()),
                secret,
                key.getKeyPrefix(),
                LocalDateTime.now()
        );
    }


    //实体转vo：列表/详情/去重。不传明文
    private ApiKeyVO toVO(ApiKey entity) {
        return toVO(entity, null);
    }

    //实体转vo 可传明文
    //只映射对外可见字段
    private ApiKeyVO toVO(ApiKey entity, String secret) {
        // 绑定的智能体：未绑定（不限）时为 null，前端据此决定是否展示下拉
        ApiKeyScope scope = entity.getScope();
        String agentId = scope == null ? null : scope.boundAgentId();
        return new ApiKeyVO(
                entity.getId() == null ? null : String.valueOf(entity.getId()),
                entity.getName(),
                secret,
                entity.getKeyPrefix(),
                apiKeyUtil.mask(entity.getKeyPrefix()),
                entity.getQpsLimit(),
                entity.getDailyLimit(),
                entity.getStatus(),
                entity.getLastUsedAt(),
                entity.getCreatedAt(),
                entity.getRevokedAt(),
                agentId
        );
    }

    //根据(userId, 幂等键)查对应的api key记录
    // userId 不能省：幂等键是"每个用户自己的请求编号"，不是全局编号。
    //   不带 userId 时，两个用户用了同一个键会查出 2 行 → selectOne 直接抛 TooManyResultsException
    private ApiKey selectByIdempotencyKey(Long userId, String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        return apiKeyMapper.selectOne(new LambdaQueryWrapper<ApiKey>()
                .eq(ApiKey::getUserId, userId)
                .eq(ApiKey::getIdempotencyKey, idempotencyKey));
    }


    /*幂等键规范化：空：null;超长：40000

拿到前端拿到的原始字符串
判断是不是空或者空格
是就返回null
不是就调用去掉空格得到清晰后的value
校验长度，超长就抛异常
返回处理好的幂等键，给上层存入数据库
     */
    private String normalizeIdempotency(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (value.length() > IDEMPOTENCY_KEY_MAX) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "幂等键长度不能超过64");
        }
        return value;
    }

    /**
     * 校验要绑定的智能体：存在、属于当前用户、且已发布。
     *
     * <p>「已发布」是硬要求：草稿态智能体没有可运行的版本，绑了这把 Key 也调不通。
     *
     * <p>不区分「不存在」和「不是你的」，两种情况都报 40400 ——
     * 否则这个接口就变成了探测别人智能体 ID 的工具。
     */
    private void validateAgentBinding(Long userId, Long agentId) {
        if (agentId == null) {
            return;
        }
        AgentEntity agent = agentMapper.selectOwnedActive(userId, agentId);
        if (agent == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "智能体不存在或不属于当前用户");
        }
        if (!AGENT_STATUS_PUBLISHED.equals(agent.getStatus()) || agent.getPublishedVersionId() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "只能绑定已发布的智能体");
        }
    }

    //查归属：不属于当前用户和不存在返回同一个码
    private ApiKey requireOwned(Long userId, Long id) {        ApiKey key = apiKeyMapper.selectOne(new LambdaQueryWrapper<ApiKey>()
                .eq(ApiKey::getId, id)
                .eq(ApiKey::getUserId, userId));
        if (key == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "api key不存在");
        }
        return key;
    }


}