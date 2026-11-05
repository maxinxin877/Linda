package com.minicoze.server.file.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.file.vo.FileUploadVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/upload")
public class FileController {
    @Autowired
    private FileService fileService;

    @Autowired
    private FileMapper fileMapper;

    @PostMapping
    public Result<FileUploadVO>upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("type") String type){
        FileEntity entity = fileService.uploadFile(file, type);


        FileUploadVO vo = new FileUploadVO();
        vo.setFileId(String.valueOf(entity.getId()));
        vo.setFileUrl(entity.getFileUrl());
        vo.setFileName(entity.getFileName());
        vo.setFileSize(entity.getFileSize());

        return Result.success(vo);
    }


    @GetMapping("/files")
    public Result<List<FileEntity>> getFiles() {
        // 用 MyBatis-Plus 自带的 selectList 方法，查全表
        List<FileEntity> list = fileMapper.selectList(null);
        return Result.success(list);
    }

    @DeleteMapping("/files/{id}")
    public Result<FileEntity> delete(@PathVariable Long id) {
        fileMapper.deleteById(id);
        return Result.success(null);
    }
}
