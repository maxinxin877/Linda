// src/pages/AppFirstPage.tsx
import React, { useState } from 'react';
import { Layout, Typography, Space, Button, Card, Row, Col } from 'antd';
import { Link } from 'react-router-dom';
import MiniCozeLogo from '../assets/miniCoze-logo.svg?react';
import {
  MessageOutlined,
  RobotOutlined,
  DatabaseOutlined,
  ApartmentOutlined,
  AppstoreOutlined,
  ApiOutlined,
} from '@ant-design/icons';
import type { ModuleItem } from '@/types';
import { isAuthenticated, isLoginWithinWindow } from '../utils/token';

const { Header, Content, Footer } = Layout;
const { Title, Paragraph } = Typography;

const AppFirstPage: React.FC = () => {
  const currentYear = new Date().getFullYear();
  // 5 分钟内登录过：CTA 直接进工作台；超窗或没登录过：一律先去登录页重新提交凭据
  const canSkipLogin = isAuthenticated() && isLoginWithinWindow();
  const ctaLink = canSkipLogin ? '/app/home' : '/login';

  // 六大模块介绍数据
  const modules = [
    {
      icon:<MessageOutlined style={{ fontSize:40, color:'#ed9ac6' }}/>,
      title:'智能对话',
      desc:'与AI智能对话，把你的想法说给它听',
      link:'/app'
    },
    {
      icon: <RobotOutlined style={{ fontSize: 40, color: '#ed9ac6' }} />,
      title: '单 Agent 搭建',
      desc: '创建和配置你的专属智能体，定义它的性格与能力',
      link: '/app/agents',
    },
    {
      icon: <DatabaseOutlined style={{ fontSize: 40, color: '#ed9ac6' }} />,
      title: 'RAG 知识库',
      desc: '上传文档，让 AI 学习你的知识，回答更专业',
      link: '/app/knowledge',
    },
    {
      icon: <ApartmentOutlined style={{ fontSize: 40, color: '#ed9ac6' }} />,
      title: '工作流',
      desc: '拖拽节点，搭建自定义 AI 流程，让 AI 自动化工作',
      link: '/app/workflow',
    },
    {
      icon: <AppstoreOutlined style={{ fontSize: 40, color: '#ed9ac6' }} />,
      title: '插件工具',
      desc: '管理 AI 可调用的工具，扩展 AI 的能力边界',
      link: '/app/plugin',
    },
    {
      icon: <ApiOutlined style={{ fontSize: 40, color: '#ed9ac6' }} />,
      title: 'API / SDK',
      desc: '获取 API Key，把 miniCoze 集成到你自己的应用',
      link: '/app/sdk',
    },
  ];

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Header
        style={{
          display: 'flex',
          alignItems: 'center',
          background: 'linear-gradient(135deg, #fdfbfb 0%, #f0f2ff 100%)',
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center' }}>
          <MiniCozeLogo style={{ height: 60 }} />
        </div>
      </Header>

      {/* ==================== 第一屏：欢迎 ==================== */}
      <Content style={{ padding: 0 }}>
        <div
          style={{
            background: 'linear-gradient(135deg, #fdfbfb 0%, #f0f2ff 100%)',
            minHeight: '630px',
            padding: 24,
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            justifyContent: 'center',
            position: 'relative',
          }}
        >
          <div style={{ textAlign: 'center', marginBottom: '60px' }}>
            <Title style={{ fontSize: 72, color: '#e997b8e6' }}>
              Welcome to miniCoze
            </Title>
            <Paragraph
              style={{ fontSize: 20, color: 'var(--text-secondary)', maxWidth: 750, margin: '0 auto 40px' }}
            >
              专为创造者打造的「智能体工坊」，让想象与 AI 并进，让搭建充满「乐趣」与「惊喜」
            </Paragraph>
            <Space size={'large'}>
              <Link to={ctaLink}>
                <Button
                  type="primary"
                  size="large"
                  style={{
                    textAlign: 'center',
                    width: 120,
                    height: 48,
                    backgroundColor: '#ed9ac6',
                    borderColor: '#e79fd8',
                  }}
                >
                  开始使用
                </Button>
              </Link>
              <Button
                size="large"
                style={{
                  textAlign: 'center',
                  width: 120,
                  height: 48,
                  borderColor: '#e79fd8',
                }}
                onClick={() => {
                  window.scrollTo({ top: window.innerHeight, behavior: 'smooth' });
                }}
              >
                了解更多
              </Button>
            </Space>
          </div>

          {/* 向下滑动提示 */}
          <div
            onClick={() => {
              window.scrollTo({ top: window.innerHeight, behavior: 'smooth' });
            }}
            style={{
              position: 'absolute',
              bottom: 40,
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              cursor: 'pointer',
            }}
          >
            <span style={{ fontSize: 13, color: 'var(--text-tertiary)', marginBottom: 8 }}>
              向下滑动探索更多
            </span>
            <span style={{ fontSize: 20, color: '#ed9ac6', animation: 'bounce 2s infinite' }}>
              ↓
            </span>
          </div>
        </div>
      </Content>

      {/* ==================== 第二屏：六大模块介绍 ==================== */}
      <Content style={{ padding: 0 }}>
        <div
          style={{
            minHeight: '100vh',
            padding: '80px 48px',
            background: 'var(--surface-card)',
            display: 'flex',
            flexDirection: 'column',
            justifyContent: 'center',
          }}
        >
          <Title level={2} style={{ textAlign: 'center', marginBottom: 16 }}>
            六大核心模块，一站式 AI 搭建平台
          </Title>
          <Paragraph
            style={{ textAlign: 'center', color: 'var(--text-tertiary)', marginBottom: 64, fontSize: 16 }}
          >
            从对话到知识库，从 Agent 到工作流，一切尽在 miniCoze
          </Paragraph>

          <Row gutter={[32, 32]} align="stretch" style={{ maxWidth: 1200, margin: '0 auto' }}>
            {modules.map((module, index) => (
              <Col
                lg={8}
                key={index}
                style={{ display: 'flex' }}
              >
                <ModuleCard module={module}/>
              </Col>
            ))}
          </Row>
        </div>
      </Content>

      {/* ===================第三屏：立即体验============= */}
      <Content style={{
          padding:0,
          background:'linear-gradient(135deg, #fdfbfb 0%, #f0f2ff 100%)',
          minHeight:'60vh',
          display:'flex',
          flexDirection: 'column',
          alignItems:'center',
          justifyContent:'center',
          marginBottom:'30px'
        }}
      >
        <Title level={2} style={{ color: '#e997b8e6', marginBottom: 24 }}>
          准备好开始了吗?
        </Title>           
        <Paragraph style={{ fontSize: 18, color: 'var(--text-secondary)', marginBottom: 40 }}>
          点击下方按钮，立即进入你的智能体工坊
        </Paragraph>
        <Link to={ctaLink}>
          <Button
            type="primary"
            size="large"
            style={{ width: 160, height: 52, fontSize: 16 }}
          >
            立即开始
          </Button>
        </Link>
      </Content>

      {/* ==================== 页脚 ==================== */}
      <Footer style={{ textAlign: 'center' }}>
        MiniCoze ©{currentYear} Created by ZHUTAO TEAM
      </Footer>
    </Layout>
  );
};

function ModuleCard({module}:{module:ModuleItem}){

  const [hovered,setHovered] = useState(false)
  const loggedIn = isAuthenticated()
  const link = loggedIn ? module.link : `/login?redirect=${encodeURIComponent(module.link)}`

  return(
  <Link to={link} style={{ display: 'block', width: '100%' }}>
    <Card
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
      bodyStyle={{
        display: 'flex',
        flexDirection: 'column',
        justifyContent: 'center',
        flex: 1,
        padding: '32px 16px',
      }}
    >
      <div style={{ marginBottom: 24 }}>{module.icon}</div>
      <Title level={4} style={{ marginBottom: 16 }}>
        {module.title}
      </Title>
      <Paragraph style={{ color: 'var(--text-secondary)', marginBottom: 0 }}>
        {module.desc}
      </Paragraph>
    </Card>
  </Link>
  )
}


export default AppFirstPage;

