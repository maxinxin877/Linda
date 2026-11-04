package com.minicoze.server.file.vo;

import lombok.Data;

@Data
public class FileUploadVO {
    private String fileId;
    private String fileUrl;
    private String fileName;
    private Long fileSize;
}
