import React from 'react';
import { Button, Result, Space } from 'antd';
import { useNavigate } from 'react-router-dom';

function NoFoundPage(){
    const navigate = useNavigate()

    return(
        <Result
        status="404"
        title="404"
        subTitle="抱歉，你访问的页面不存在，可能已被删除或链接有误。"
        extra={
            <Space size="middle">
                <Button type='primary' onClick={()=>navigate('/app')}>返回首页</Button>
                <Button type='primary' onClick={()=>navigate(-1)}>返回上一页</Button>
            </Space>
        }
        style={{
            minHeight:'80vh',
            display:'flex',
            flexDirection:'column',
            justifyContent:'center'
        }}
      />
    )
}

export default NoFoundPage