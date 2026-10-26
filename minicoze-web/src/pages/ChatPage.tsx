// src/pages/ChatPage.tsx
import { Typography, Row, Col, Card } from 'antd';
import { Link } from 'react-router-dom';
import {
  HomeOutlined,
  RobotOutlined,
  DatabaseOutlined,
  ApartmentOutlined,
  AppstoreOutlined,
  ApiOutlined,
  SettingOutlined,
  FileOutlined,
} from '@ant-design/icons';
import { useState } from 'react';
import type { ModuleItem } from '@/types';

const { Title, Paragraph } = Typography;


function ChatPage() {
 
  const modules = [
    { icon: <HomeOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '工作台', desc: '查看你的使用数据和快捷入口', link: '/app/home' },
    { icon: <RobotOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: 'Agent 搭建', desc: '创建和配置你的专属智能体', link: '/app/agent' },
    { icon: <DatabaseOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '知识库', desc: '上传文档，让 AI 学习你的知识', link: '/app/knowledge' },
    { icon: <ApartmentOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '工作流', desc: '拖拽节点，搭建自定义 AI 流程', link: '/app/workflow' },
    { icon: <AppstoreOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '插件', desc: '管理 AI 可调用的工具', link: '/app/plugin' },
    { icon: <ApiOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: 'API / SDK', desc: '获取 API Key，集成到你的应用', link: '/app/sdk' },
    { icon: <FileOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '文件资源', desc: '管理知识库中的文件', link: '/app/knowledge/files' },
    { icon: <SettingOutlined style={{ fontSize: 32, color: '#ed9ac6' }} />, title: '设置', desc: '个性化你的 miniCoze', link: '/app/settings' },
  ];

  return (
    <div>
      {/* ==================== 上半部分：对话窗口 ==================== */}
      <div style={{ height: '80vh', display: 'flex', flexDirection: 'column', position: 'relative' }}>
        {/* 对话窗口占位 */}
        <div
          style={{
            flex: 1,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            color: '#999',
            fontSize: 16,
          }}
        >
          💬 对话窗口（由对话模块负责人填充）
        </div>

        {/* 渐变遮罩 + 向下滑动提示 */}
        <div
          onClick={() => {
            window.scrollTo({ top: window.innerHeight * 0.8, behavior: 'smooth' });
          }}
          style={{
            position: 'absolute',
            bottom: 0,
            left: 0,
            right: 0,
            height: 140,
            background: 'linear-gradient(to bottom, rgba(255,255,255,0), rgba(255,255,255,0.95))',
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'flex-end',
            paddingBottom: 24,
            cursor: 'pointer',
          }}
        >
          <span style={{ fontSize: 13, color: '#999', marginBottom: 8 }}>
            向下滑动探索更多功能
          </span>
          <span
            style={{
              fontSize: 20,
              color: '#ed9ac6',
              animation: 'bounce 2s infinite',
            }}
          >
            ↓
          </span>
        </div>
      </div>

      {/* ==================== 下半部分：其他模块入口 ==================== */}
      <div style={{ padding: '80px 48px', background: '#fafafa', borderRadius: 8 }}>
        <Title level={2} style={{ textAlign: 'center', marginBottom: 16 }}>
          探索更多功能
        </Title>
        <Paragraph style={{ textAlign: 'center', color: '#999', marginBottom: 48 }}>
          从工作台到工作流，一切尽在 miniCoze
        </Paragraph>

       <Row gutter={[24, 24]} align="stretch">
        {modules.map((module, index) => (
          <Col xs={24} sm={12} md={8} lg={6} key={index} style={{ display: 'flex' }}>
            <ModuleCard module={module}/>
          </Col>
          ))}
      </Row>
      </div>
    </div>
  );
}


function ModuleCard({module}: {module:ModuleItem}){
   const [hovered,setHovered] = useState(false)
   return (

    <Link to={module.link} style={{ display: 'block', width: '100%' }}>
      <Card
        onMouseEnter={() => setHovered(true)}
        onMouseLeave={() => setHovered(false)}
        bordered={false}
        style={{
          height: '100%',       
          width: '100%',        
          borderRadius: 12,
          boxShadow: '0 4px 20px rgba(237, 154, 198, 0.08)',
          textAlign: 'center',
          padding: '16px 8px',
          display: 'flex',      
          flexDirection: 'column',
          border: hovered ? '1px solid #ed9ac6' : '1px solid transparent', 
        }}
        bodyStyle={{
          display: 'flex',
          flexDirection: 'column',
          justifyContent: 'center',
          flex: 1,               
        }}
      >
        <div style={{ marginBottom: 16 }}>{module.icon}</div>
        <Title level={5} style={{ marginBottom: 8 }}>{module.title}</Title>
        <Paragraph style={{ color: '#999', fontSize: 13, marginBottom: 0 }}>
          {module.desc}
        </Paragraph>
      </Card>
    </Link>
   )
}


export default ChatPage;