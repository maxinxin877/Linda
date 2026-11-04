package com.minicoze.server.file.service;

import com.minicoze.server.file.entity.FileEntity;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件服务接口
 * 作用：定义文件上传的标准动作。接口只规定“做什么”，不负责“怎么做”。
 */
public interface FileService {
    /**
     * 上传文件的核心方法
     * @param file 前端传来的文件对象
     * @param type 文件类型（比如 avatar, image, file），用于在 OSS 里分目录存放
     * @return 上传成功后，阿里云返回的可以公开访问的完整 URL
     */
    FileEntity uploadFile(MultipartFile file, String type);
}
