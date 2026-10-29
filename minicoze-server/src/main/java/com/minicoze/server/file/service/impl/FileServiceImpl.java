package com.minicoze.server.file.service.impl;

import com.aliyun.oss.OSS;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import com.minicoze.server.file.service.FileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.UUID;

@Service
public class FileServiceImpl implements FileService {



    @Autowired
    private OSS ossClient;

    @Autowired
    private FileMapper fileMapper;

    @Value("${aliyun.oss.bucket}")
    private String bucketName;

    @Value("${aliyun.oss.endpoint}")
    private String endpoint;

    @Override
    public String uploadFile(MultipartFile file,String type){
        try{
    //       取文件后缀
            String originalFilename = file.getOriginalFilename();
            String extension =  originalFilename != null && originalFilename.contains(".")?
                    originalFilename.substring(originalFilename.lastIndexOf(".")) : "";

    //      生成新文件名
            String newFileName = UUID.randomUUID().toString()+extension;

            String date = new SimpleDateFormat("yyyyMMddHHmmss").format(new Date());

    //        拼接完整路径
            String objectName = type + '/' + date + '/' + newFileName;

    //        上传文件
            ossClient.putObject(bucketName,objectName,file.getInputStream());

            String fileUrl = "https://"+bucketName+"."+endpoint.replace("https://","")+"/"+objectName;

    //      传入数据库
            FileEntity entity = new FileEntity();
            entity.setFileName(originalFilename);
            entity.setFileUrl(fileUrl);
            entity.setFileSize(file.getSize());
            entity.setFileType(type);
            entity.setMimeType(file.getContentType());
            // entity.setUploaderId("xxx"); // 获取到用户ID，可以加上
            entity.setCreatedAt(LocalDateTime.now());
            fileMapper.insert(entity);

            // 返回访问路径
            return fileUrl;

        }catch (IOException e){
            throw new RuntimeException("文件上传失败", e);
        }

    }

}
