import EmptyState from "@/components/status/EmptyState"

function FileListPage (){
    return (
        <div>
            <EmptyState type="upload" title="暂无文件" description="点击上传按钮添加文件"/>
        </div>
    ) 
}

export default FileListPage