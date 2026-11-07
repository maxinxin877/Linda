package com.minicoze.server.file.service;

import com.minicoze.server.file.entity.FileEntity;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文件服务接口
 * 作用：定义文件上传的标准动作。接口只规定"做什么"，不负责"怎么做"。
 */
public interface FileService {

    /** 允许的上传通道。放行任意字符串会让 ../ 之类的值拼进 OSS 路径 */
    String TYPE_FILE = "file";
    String TYPE_IMAGE = "image";
    String TYPE_AVATAR = "avatar";

    /**
     * 上传文件的核心方法
     * @param file 前端传来的文件对象
     * @param type 上传通道（file / image / avatar），决定格式白名单与 OSS 目录
     * @return 入库后的文件实体
     */
    FileEntity uploadFile(MultipartFile file, String type);

    /**
     * 按归属查询文件列表。
     *
     * <p>为什么必须带 userId：改造前用的是 {@code selectList(null)} 查全表，
     * 任何登录用户都能看到别人的文件。
     *
     * @param userId 当前用户 id
     * @return 本人可见的文件（含系统内置 uploader_id = "0"）
     */
    List<FileEntity> listVisible(Long userId);

    /**
     * 删除文件：先删 OSS 对象，再删库记录。
     *
     * @param id     文件 id
     * @param userId 当前用户 id，用于归属校验
     */
    void deleteFile(Long id, Long userId);

    /**
     * 按 id 取文件并做归属校验。
     *
     * @param id     文件 id
     * @param userId 当前用户 id；为 null 表示不做归属校验（内部调用场景）
     * @return 文件实体；不存在或无权访问时返回 null
     */
    FileEntity findVisible(Long id, Long userId);
}
