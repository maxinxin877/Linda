package com.minicoze.server.conversation.service.impl;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.minicoze.server.conversation.service.IdGeneratorService;

/** {@link IdGeneratorService} 实现，委托 MyBatis-Plus 的 {@code IdWorker}（单机雪花）。 */
@Service
public class IdGeneratorServiceImpl implements IdGeneratorService {

    @Override
    public long nextId() {
        return IdWorker.getId();
    }
}