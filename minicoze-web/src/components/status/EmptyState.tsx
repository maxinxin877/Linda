import type { ReactNode } from "react";
import { Empty } from "antd";

// custom表示自定义
type EmptyType = 'list' | 'search' | 'upload' | 'custom';

interface EmptyStateProps {
    type?:EmptyType;
    title?:string;
    description?:string;
    action?:ReactNode;
}


const EMPTY_TEXT: Record<EmptyType,{ title:string; description:string }> = {
    list:{title:'暂无数据', description:'还没有任何记录'},
    search:{title:'没有找到相关内容', description:'试试其他关键词'},
    upload:{title:'还没有上传文件',description:'上传文件后既可开始使用'},
    custom:{title:'暂无数据',description:''}
}

function EmptyState ({
    type = 'list',
    title,
    description,
    action,
}:EmptyStateProps){
    const text = EMPTY_TEXT[type];

    return(
        <Empty 
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={
                <div style={{textAlign:'center'}}>
                    <div style={{ fontSize: 16, color: 'rgba(0, 0, 0, 0.88)', marginBottom: 8 }}>
                        {title || text.title}
                    </div>
                    <div style={{ fontSize: 14, color: 'rgba(0, 0, 0, 0.45)' }}>
                        {description || text.description}
                    </div>
                </div>
            }
            style={{padding:'40px 0'}}
        >
            {action}
        </Empty>
    )
}

export default EmptyState;