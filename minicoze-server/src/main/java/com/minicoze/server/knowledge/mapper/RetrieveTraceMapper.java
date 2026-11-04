package com.minicoze.server.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.knowledge.entity.RetrieveTraceEntity;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/** retrieve_trace 持久层（纯注解，无 XML）。 */
public interface RetrieveTraceMapper extends BaseMapper<RetrieveTraceEntity> {

    @Delete("DELETE FROM retrieve_trace WHERE created_at < #{before}")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}