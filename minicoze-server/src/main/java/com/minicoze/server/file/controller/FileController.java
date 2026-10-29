package com.minicoze.server.file.controller;

import com.minicoze.server.common.Result;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.file.vo.FileUploadVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/upload")
public class FileController {
    @Autowired
    private FileService fileService;

    @PostMapping
    public Result<FileUploadVO>upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("type") String type){
        String fileUrl = fileService.uploadFile(file,type);

        FileUploadVO vo = new FileUploadVO();
        vo.setFileUrl(fileUrl);
        vo.setFileName(file.getOriginalFilename());
        vo.setFileSize(file.getSize());

        return Result.success(vo);
    }

}
