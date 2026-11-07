package com.minicoze.server.file.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.minicoze.server.file.entity.FileEntity;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;

/**
 * 文件数据访问层
 * 继承 BaseMapper 后，自动拥有 insert, delete, update, select 等基础方法
 */
@Mapper
public interface FileMapper extends BaseMapper<FileEntity> {

    /**
     * 按归属查询可见文件。
     *
     * <p>改造前 Controller 用的是 {@code selectList(null)} 查全表，任何登录用户都能看到别人的文件。
     *
     * <p>为什么要把 {@code uploader_id} 为空的也带上：该字段是这次改造才开始写入的，
     * 存量记录全为空。不带上的话，改造上线后所有人都会突然「看不到自己的文件」。
     * 语义与模型管理模块的 {@code created_by = 0}（系统内置）保持一致。
     */
    default List<FileEntity> selectVisibleTo(String uploaderId) {
        return selectList(new LambdaQueryWrapper<FileEntity>()
                .and(w -> w.eq(FileEntity::getUploaderId, uploaderId)
                        .or().eq(FileEntity::getUploaderId, "0")
                        .or().isNull(FileEntity::getUploaderId)
                        .or().eq(FileEntity::getUploaderId, ""))
                .orderByDesc(FileEntity::getCreatedAt));
    }
}
