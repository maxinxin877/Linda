import { CSSProperties, ReactNode, useState } from "react";
import { Card, CardProps } from "antd";

interface HoverCardProps extends Omit<CardProps,'bodyStyle'>{
    children?:ReactNode;
    bodyStyle?:CSSProperties;
}

/**
 * 统一样式的悬浮卡片
 * 
 * 用途：首页模块卡片、知识库卡片等需要悬浮变粉色边框的场景
 */
function HoverCard({
    children,
    bodyStyle={},
    ...rest
}:HoverCardProps){

    const finalBodyStyle = {
        display: 'flex',
        flexDirection: 'column',
        justifyContent: 'center',
        flex: 1,
        padding: '32px 16px',
        ...bodyStyle
    } as CSSProperties;
    const [hovered,setHovered] = useState(false);

    return(

    <Card
      {...rest}  
      onMouseEnter={() => setHovered(true)}
      onMouseLeave={() => setHovered(false)}
      hoverable
      bordered={false}
      style={{
        height: '100%',
        width: '100%',
        borderRadius: 16,
        boxShadow: '0 4px 20px rgba(12, 7, 10, 0.1)',
        textAlign: 'center',
        padding: '16px 8px',
        display: 'flex',
        flexDirection: 'column',
        border: hovered ? '1px solid #ed9ac6' : '1px solid transparent',
      }}
      // antd 5.14+ 已废弃 Card 的 bodyStyle，改用 styles.body；
      // 对外 props 名保持 bodyStyle 不变，调用方无需改动
      styles={{ body: finalBodyStyle }}
    >        {children}
    </Card>
    )
}


export default HoverCard;