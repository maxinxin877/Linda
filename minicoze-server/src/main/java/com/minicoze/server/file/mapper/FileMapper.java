package com.minicoze.server.file.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.file.entity.FileEntity;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文件数据访问层
 * 继承 BaseMapper 后，自动拥有 insert, delete, update, select 等基础方法
 */
@Mapper
public interface FileMapper extends BaseMapper<FileEntity> {
}
