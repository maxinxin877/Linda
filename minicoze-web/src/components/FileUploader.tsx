import { http } from '@/utils/request';
import { Button, message, Upload } from 'antd';
import type { UploadProps, UploadFile } from 'antd/es/upload/interface';
import { useState } from 'react';
import { UploadOutlined } from '@ant-design/icons';

interface FileUploaderProps{
    type?:'avatar' | 'image' | 'file';
    onSuccess?: (url: string, file: UploadFile) => void;
    accept?:string;
    buttonText?:string;
    maxSizeMB?:number;
}


function FileUploader({
    type='file',
    onSuccess,
    accept,
    buttonText='点击上传',
    maxSizeMB
}:FileUploaderProps){
    const [fileList,setFileList] = useState<UploadFile[]>([]);
    const [uploading,setUploading] = useState(false);

    const defaultAccept = accept || (type === 'avatar' || type === 'image' ? 'image/*' : '.pdf,.md,.doc,.docx,.txt');
    const defaultMaxSizeMB = maxSizeMB || (type === 'file' ? 10 : 5);

    const beforeUpload = (file : File) => {
        const fileSizeInMB = file.size / (1024 * 1024);
        const isLtMax = fileSizeInMB < defaultMaxSizeMB;
        if(!isLtMax){
            message.error(`文件大小不能超过${defaultMaxSizeMB}MB!`);
            return Upload.LIST_IGNORE;
        }
        return true;
    };

    const customRequest : UploadProps['customRequest'] = async (options)=>{
        const {file,onSuccess:onUploadSuccess,onError} = options;

        const formData = new FormData();
        formData.append('file',file as File);
        formData.append('type',type);

        try{
            setUploading(true);
            // 不手动设 Content-Type：axios 会自动带 multipart/form-data + boundary，
            // 手写（且之前拼错成 mutipart）会丢 boundary，后端解析不到文件。
            const res = await http.post<{fileUrl:string}>('/upload',formData)
    
            if(res?.fileUrl){
                message.success('上传成功');

                const uploaded = { url: res.fileUrl, name: (file as File).name } as UploadFile;
                // antd 的 onUploadSuccess 签名是 (response, xhr?)：第一个是服务端响应，不是文件
                onUploadSuccess?.(res.fileUrl, undefined);
                onSuccess?.(res.fileUrl, uploaded);
            }
        }catch(error){
            console.error('上传失败',error);
            message.error('上传失败，请检查网络或后端接口');
            onError?.(error as Error);
        }finally{
            setUploading(false);
        }
    };

    return(
        <Upload
            accept={defaultAccept}
            fileList={fileList}
            maxCount={1} // 限制一次只能传一个文件（如果你需要多选，改成 10 之类的）
            beforeUpload={beforeUpload}
            customRequest={customRequest}
            onChange={(info) => setFileList(info.fileList)} // 同步文件列表状态
            onRemove={() => setFileList([])}                // 移除文件时清空状态
        >
            <Button icon={<UploadOutlined/>} loading={uploading}>
                {buttonText}
            </Button>
        </Upload>
    )
}

export default FileUploader;