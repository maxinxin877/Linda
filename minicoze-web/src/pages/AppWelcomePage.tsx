/**
 * ============================================================================
 * 组件名称：AppFirstPage (LingDa 智能体开发平台 - 首页/落地页)
 * ============================================================================
 * 
 * 【核心作用】
 * 该组件负责渲染 LingDa 平台的官方营销首页（Landing Page）。它综合使用了 
 * Ant Design (antd) 栅格系统和原生 CSS，向用户展示平台的核心功能、应用场景、
 * 搭建流程及平台优势，最终引导用户（新用户登录 / 老用户进入控制台）开始使用产品。
 * 
 * 【文件结构与逻辑说明】
 * 1. 数据配置区 (Constants)：
 *    - 顶部定义了全局设计规范 Token (常量 C)，统一管理全站的主题色和阴影。
 *    - 定义了 modules, steps, scenarios, advantages 等静态数据数组，
 *      通过 map 遍历渲染，极大提高了代码的复用性和可维护性。
 * 
 * 2. 路由与鉴权逻辑 (Auth & Routing)：
 *    - 利用封装的 isAuthenticated 和 isLoginWithinWindow 方法判断用户登录状态。
 *    - ctaLink 变量决定了核心按钮的跳转方向（未登录去 /login，已登录去 /app/home）。
 *    - getModuleLink 方法实现了未登录用户点击功能卡片时，自动携带 redirect 参数
 *      跳转到登录页，并在登录成功后自动跳回原目标的“拦截”逻辑。
 * 
 * 3. 页面结构与区块 (Sections)：
 *    - Header 导航栏：吸顶设计，包含 Logo、锚点导航菜单和快捷登录/进入按钮。
 *    - Hero 主视觉区：左文右图布局。右侧是一个纯 CSS 绘制的“产品工作台示意图”，
 *      用于向用户直观展示产品界面形态，增强信任感。
 *    - Features 核心功能：通过栅格展示六大模块卡片（对话、Agent、RAG、工作流等）。
 *    - Workflow 搭建流程：横向展示 5 个使用步骤。
 *    - Scenarios 应用场景 & Advantages 优势：展示业务价值。
 *    - CTA 行动号召区：页面底部的强力转化按钮。
 *    - Footer 页脚：包含 Logo（通过 filter 滤镜强行反色变白）、站点导航和版权信息。
 * 
 * 4. 样式实现 (Styling)：
 *    - 采用 `<style>` 标签内联原生 CSS 的方案，避免了繁琐的 CSS Module 引入。
 *    - CSS 中广泛使用了媒体查询（@media），完美适配了桌面端、平板 (900px) 
 *      和手机端 (600px) 的响应式布局。
 *    - 加入了 prefers-reduced-motion 媒体查询，照顾了有“减少动态效果”偏好的用户。
 * 
 * ============================================================================
 */

import { Layout, Typography, Button, Card, Row, Col, Space, Tag } from 'antd';
import { Link } from 'react-router-dom';
import LingDaLogo from '../assets/lingda-logo-refined.svg?react';
import {
  MessageOutlined,
  RobotOutlined,
  DatabaseOutlined,
  ApartmentOutlined,
  AppstoreOutlined,
  ApiOutlined,
  ArrowRightOutlined,
  ArrowDownOutlined,
  CheckCircleOutlined,
  CloudServerOutlined,
  SafetyCertificateOutlined,
  ThunderboltOutlined,
  CustomerServiceOutlined,
  FileSearchOutlined,
  EditOutlined,
  CodeOutlined,
  DeploymentUnitOutlined,
  SettingOutlined,
} from '@ant-design/icons';
import { isAuthenticated, isLoginWithinWindow } from '../utils/token';

const { Header, Content, Footer } = Layout;
const { Title, Paragraph, Text } = Typography;

// ==================== 统一设计规范 ====================

const C = {
  primary: '#1E88E5',
  primaryLight: '#42A5F5',
  cyan: '#00BCD4',
  navy: '#102A43',
  text: '#243B53',
  secondary: '#627D98',
  pale: '#EAF4FF',
  bg: '#FFFFFF',
  border: '#E8EEF5',
  gradient: 'linear-gradient(135deg,#F5FAFF 0%,#FFFFFF 55%,#EDF7FF 100%)',
  shadow: '0 8px 32px rgba(30,75,120,0.07)',
};

const modules = [
  {
    icon: <MessageOutlined />,
    title: '智能对话',
    subtitle: 'AI Conversation',
    desc: '与大语言模型进行自然交互，支持多轮对话和智能问答。',
    tags: ['多轮对话', '模型调用'],
    link: '/app',
  },
  {
    icon: <RobotOutlined />,
    title: 'Agent 智能体',
    subtitle: 'AI Agent Builder',
    desc: '自定义角色、提示词和工具，构建具有专属能力的 AI 助手。',
    tags: ['角色配置', '工具调用'],
    link: '/app/agents',
  },
  {
    icon: <DatabaseOutlined />,
    title: 'RAG 知识库',
    subtitle: 'Knowledge Base',
    desc: '接入企业文档，构建知识检索能力，让 AI 回答更有依据。',
    tags: ['文档管理', '知识检索'],
    link: '/app/knowledge',
  },
  {
    icon: <ApartmentOutlined />,
    title: '工作流',
    subtitle: 'Workflow',
    desc: '通过可视化节点编排，将复杂任务拆解为自动化执行流程。',
    tags: ['流程编排', '自动执行'],
    link: '/app/workflow',
  },
  {
    icon: <AppstoreOutlined />,
    title: '插件工具',
    subtitle: 'Plugin Center',
    desc: '管理和扩展外部工具，让 Agent 具备更丰富的执行能力。',
    tags: ['插件管理', '能力扩展'],
    link: '/app/plugin',
  },
  {
    icon: <ApiOutlined />,
    title: 'API / SDK',
    subtitle: 'Developer Platform',
    desc: '通过标准化接口接入 AI 能力，支持应用集成和二次开发。',
    tags: ['API 接入', '开发集成'],
    link: '/app/sdk',
  },
];

const steps = [
  {
    number: '01',
    icon: <SettingOutlined />,
    title: '模型接入',
    desc: '配置模型服务商、API Key 和模型参数。',
  },
  {
    number: '02',
    icon: <DatabaseOutlined />,
    title: '知识构建',
    desc: '上传企业文档，建立专属知识库。',
  },
  {
    number: '03',
    icon: <RobotOutlined />,
    title: '创建 Agent',
    desc: '定义角色、提示词和工具调用能力。',
  },
  {
    number: '04',
    icon: <ApartmentOutlined />,
    title: '流程编排',
    desc: '组合节点，构建自动化业务流程。',
  },
  {
    number: '05',
    icon: <CodeOutlined />,
    title: '应用集成',
    desc: '通过 API / SDK 将智能能力接入业务。',
  },
];

const scenarios = [
  {
    icon: <CustomerServiceOutlined />,
    title: '智能客服',
    desc: '结合企业知识库，构建能够理解业务问题的智能客服助手。',
    tag: '客户服务',
  },
  {
    icon: <FileSearchOutlined />,
    title: '企业知识问答',
    desc: '整合内部文档和业务资料，快速检索和获取知识。',
    tag: '知识管理',
  },
  {
    icon: <EditOutlined />,
    title: '内容创作',
    desc: '利用专属 Agent 辅助生成文案、报告和各类业务内容。',
    tag: '内容生产',
  },
  {
    icon: <DeploymentUnitOutlined />,
    title: '业务自动化',
    desc: '通过工作流连接不同任务，实现业务流程自动执行。',
    tag: '流程自动化',
  },
];

const advantages = [
  {
    icon: <CloudServerOutlined />,
    title: '多模型接入',
    desc: '统一管理不同模型服务，按业务需求灵活选择。',
  },
  {
    icon: <DatabaseOutlined />,
    title: '知识增强',
    desc: '通过 RAG 检索增强，让智能体具备领域知识。',
  },
  {
    icon: <ThunderboltOutlined />,
    title: '灵活编排',
    desc: '通过 Agent 和工作流组合，构建复杂 AI 应用。',
  },
  {
    icon: <SafetyCertificateOutlined />,
    title: '统一管理',
    desc: '集中管理模型、知识库、工具和应用配置。',
  },
];

// ==================== 首页主体 ====================

const AppFirstPage = () => {
  const currentYear = new Date().getFullYear();

  const canSkipLogin = isAuthenticated() && isLoginWithinWindow();
  const ctaLink = canSkipLogin ? '/app/home' : '/login';

  const getModuleLink = (link: string) =>
    isAuthenticated()
      ? link
      : `/login?redirect=${encodeURIComponent(link)}`;

  return (
    <Layout className="lingda-page">

      <style>{`
        * {
          box-sizing: border-box;
        }

        html {
          scroll-behavior: smooth;
        }

        .lingda-page {
          background: #fff;
          color: ${C.text};
        }

        .lingda-header {
          height: 72px;
          padding: 0 7%;
          display: flex;
          align-items: center;
          justify-content: space-between;
          background: rgba(255,255,255,.94);
          backdrop-filter: blur(16px);
          border-bottom: 1px solid ${C.border};
          position: sticky;
          top: 0;
          z-index: 100;
        }

        .lingda-nav {
          display: flex;
          align-items: center;
          gap: 32px;
        }

        .lingda-nav a {
          color: ${C.secondary};
          font-size: 14px;
          transition: color .2s;
        }

        .lingda-nav a:hover {
          color: ${C.primary};
        }

        .lingda-container {
          max-width: 1200px;
          width: calc(100% - 48px);
          margin: 0 auto;
        }

        .lingda-section {
          padding: 100px 24px;
        }

        .lingda-section-title {
          text-align: center;
          margin-bottom: 56px;
        }

        .lingda-section-title h2 {
          color: ${C.navy};
          font-size: 36px;
          font-weight: 750;
        }

        .lingda-section-title p {
          color: ${C.secondary};
          font-size: 16px;
          margin-top: 14px;
        }

        .lingda-hero {
          min-height: 680px;
          padding: 80px 24px;
          display: flex;
          align-items: center;
          background: ${C.gradient};
          position: relative;
          overflow: hidden;
        }

        .lingda-hero::before {
          content: '';
          position: absolute;
          width: 650px;
          height: 650px;
          border-radius: 50%;
          background: radial-gradient(
            circle,
            rgba(66,165,245,.13),
            transparent 70%
          );
          right: -120px;
          top: -100px;
          pointer-events: none;
        }

        .lingda-hero-inner {
          max-width: 1200px;
          width: 100%;
          margin: auto;
          display: grid;
          grid-template-columns: 1.05fr .95fr;
          gap: 64px;
          align-items: center;
          position: relative;
          z-index: 1;
        }

        .lingda-eyebrow {
          display: inline-flex;
          align-items: center;
          gap: 8px;
          color: ${C.primary};
          background: ${C.pale};
          border-radius: 20px;
          padding: 8px 16px;
          font-size: 13px;
          font-weight: 600;
          margin-bottom: 24px;
        }

        .lingda-hero-title {
          font-size: clamp(42px,5vw,64px) !important;
          line-height: 1.18 !important;
          font-weight: 800 !important;
          color: ${C.navy} !important;
          margin-bottom: 24px !important;
          letter-spacing: -1.5px;
        }

        .lingda-gradient-text {
          background: linear-gradient(
            120deg,
            ${C.primary},
            ${C.cyan}
          );
          -webkit-background-clip: text;
          -webkit-text-fill-color: transparent;
        }

        .lingda-hero-desc {
          max-width: 560px;
          font-size: 17px;
          line-height: 1.9;
          color: ${C.secondary};
          margin-bottom: 36px;
        }

        .lingda-primary-btn {
          height: 40px;
          padding: 0 30px;
          border-radius: 26px;
          border: none;
          font-weight: 600;
          background: linear-gradient(
            120deg,
            ${C.primary},
            ${C.primaryLight}
          );
          box-shadow: 0 8px 20px rgba(30,136,229,.22);
        }

        .lingda-primary-btn:hover {
          transform: translateY(-2px);
          box-shadow: 0 12px 24px rgba(30,136,229,.3);
        }

        .lingda-secondary-btn {
          height: 50px;
          padding: 0 28px;
          border-radius: 26px;
          color: ${C.primary};
          border-color: #C9DFF5;
        }

        .lingda-product {
          background: #fff;
          border: 1px solid #E5EDF6;
          border-radius: 18px;
          box-shadow: 0 24px 70px rgba(24,64,110,.13);
          overflow: hidden;
          transform: perspective(1000px) rotateY(-3deg);
        }

        .lingda-product-top {
          height: 48px;
          padding: 0 18px;
          display: flex;
          align-items: center;
          gap: 7px;
          border-bottom: 1px solid ${C.border};
          background: #FBFDFF;
        }

        .lingda-dot {
          width: 9px;
          height: 9px;
          border-radius: 50%;
          background: #D5E1EE;
        }

        .lingda-product-body {
          display: grid;
          grid-template-columns: 115px 1fr;
          min-height: 330px;
        }

        .lingda-product-sidebar {
          background: #F7FAFE;
          padding: 20px 12px;
          border-right: 1px solid ${C.border};
        }

        .lingda-side-item {
          padding: 11px 8px;
          font-size: 11px;
          color: ${C.secondary};
          border-radius: 7px;
          margin-bottom: 8px;
        }

        .lingda-side-active {
          background: #E6F2FF;
          color: ${C.primary};
          font-weight: 600;
        }

        .lingda-product-main {
          padding: 24px 20px;
        }

        .lingda-product-heading {
          font-size: 17px;
          font-weight: 700;
          color: ${C.navy};
          margin-bottom: 18px;
        }

        .lingda-product-card {
          padding: 16px;
          border: 1px solid ${C.border};
          border-radius: 10px;
          margin-bottom: 14px;
        }

        .lingda-product-label {
          font-size: 10px;
          color: ${C.secondary};
          margin-bottom: 10px;
        }

        .lingda-product-value {
          font-size: 14px;
          color: ${C.navy};
          font-weight: 600;
        }

        .lingda-product-progress {
          height: 6px;
          background: #EAF1F8;
          border-radius: 10px;
          overflow: hidden;
          margin-top: 12px;
        }

        .lingda-product-progress span {
          display: block;
          width: 72%;
          height: 100%;
          background: linear-gradient(90deg,${C.primary},${C.cyan});
          border-radius: 10px;
        }

        .lingda-value-strip {
          background: #fff;
          border-bottom: 1px solid ${C.border};
          padding: 26px 24px;
        }

        .lingda-value-item {
          text-align: center;
          padding: 10px;
          color: ${C.secondary};
          font-size: 14px;
        }

        .lingda-value-item strong {
          color: ${C.navy};
          font-size: 16px;
          display: block;
          margin-bottom: 6px;
        }

        .lingda-module-card {
          height: 100%;
          border-radius: 16px !important;
          border: 1px solid ${C.border} !important;
          box-shadow: none !important;
          transition: all .25s ease !important;
        }

        .lingda-module-card:hover {
          transform: translateY(-7px);
          border-color: #A9D2FA !important;
          box-shadow: ${C.shadow} !important;
        }

        .lingda-icon {
          width: 56px;
          height: 56px;
          display: flex;
          align-items: center;
          justify-content: center;
          border-radius: 15px;
          background: ${C.pale};
          color: ${C.primary};
          font-size: 25px;
          margin-bottom: 22px;
        }

        .lingda-step {
          text-align: center;
          padding: 28px 16px;
          height: 100%;
        }

        .lingda-step-number {
          font-size: 13px;
          font-weight: 700;
          color: ${C.primary};
          margin-bottom: 16px;
          letter-spacing: 2px;
        }

        .lingda-step-icon {
          width: 62px;
          height: 62px;
          margin: 0 auto 22px;
          border-radius: 18px;
          display: flex;
          justify-content: center;
          align-items: center;
          background: #fff;
          color: ${C.primary};
          font-size: 26px;
          box-shadow: 0 5px 22px rgba(30,136,229,.1);
        }

        .lingda-scenario {
          height: 100%;
          padding: 30px;
          background: #fff;
          border: 1px solid ${C.border};
          border-radius: 16px;
          transition: .25s;
        }

        .lingda-scenario:hover {
          transform: translateY(-5px);
          box-shadow: ${C.shadow};
        }

        .lingda-advantage {
          padding: 28px 22px;
          border-radius: 14px;
          background: #fff;
          border: 1px solid ${C.border};
          height: 100%;
        }

        .lingda-cta {
          text-align: center;
          padding: 100px 24px;
          background: ${C.gradient};
        }

        .lingda-footer {
          background: #102A43;
          color: #D4E0EC;
          padding: 48px 7%;
        }

        .lingda-footer a {
          color: #D4E0EC;
        }

        .lingda-footer a:hover {
          color: #fff;
        }

        @media(max-width: 900px) {
          .lingda-hero-inner {
            grid-template-columns: 1fr;
            gap: 50px;
          }

          .lingda-product {
            transform: none;
            max-width: 620px;
            width: 100%;
            margin: auto;
          }

          .lingda-nav {
            gap: 14px;
          }

          .lingda-section {
            padding: 75px 20px;
          }
        }

        @media(max-width: 600px) {
          .lingda-header {
            padding: 0 16px;
          }

          .lingda-nav {
            display: none;
          }

          .lingda-hero {
            padding: 70px 20px;
            min-height: auto;
          }

          .lingda-hero-title {
            font-size: 42px !important;
          }

          .lingda-hero-desc {
            font-size: 15px;
          }

          .lingda-section-title h2 {
            font-size: 27px;
          }

          .lingda-product-body {
            grid-template-columns: 82px 1fr;
          }

          .lingda-product-sidebar {
            padding: 14px 7px;
          }

          .lingda-product-main {
            padding: 16px 10px;
          }

          .lingda-product-card {
            padding: 11px;
          }

          .lingda-cta {
            padding: 75px 20px;
          }
        }

        @media(prefers-reduced-motion: reduce) {
          .lingda-module-card,
          .lingda-scenario,
          .lingda-primary-btn {
            transition: none !important;
          }
        }
      `}</style>

      {/* ==================== 1. 顶部导航 ==================== */}

      <Header className="lingda-header" style={{ padding: '0 40px' }}>
        <Link to="/">
          <LingDaLogo style={{ height: 40, display: 'block' }} />
        </Link>

        <nav className="lingda-nav">
          <a href="#features">核心功能</a>
          <a href="#workflow">搭建流程</a>
          <a href="#scenarios">应用场景</a>
          <a href="#advantages">平台优势</a>
        </nav>

        <Link to={ctaLink}>
          <Button type="primary" className="lingda-primary-btn">
            开始使用 <ArrowRightOutlined />
          </Button>
        </Link>
      </Header>
      {/* ========================内容区============================== */}
      <Content>

        {/* ==================== 2. Hero 主视觉 ==================== */}

        <section className="lingda-hero">
          <div className="lingda-hero-inner">

            <div>
              <div className="lingda-eyebrow">
                <ThunderboltOutlined />
                AI Agent Development Platform
              </div>

              <Title className="lingda-hero-title">
                让 AI 能力
                <br />
                <span className="lingda-gradient-text">
                  真正融入业务
                </span>
              </Title>

              <Paragraph className="lingda-hero-desc">
                灵搭 是面向 AI 应用构建的智能体开发平台。
                从模型接入、知识库管理，到 Agent 构建与工作流编排，
                帮助开发者和企业将 AI 创意转化为实际应用。
              </Paragraph>

              <Space size={16} wrap>
                <Link to={ctaLink}>
                  <Button type="primary" className="lingda-primary-btn">
                    立即开始构建 <ArrowRightOutlined />
                  </Button>
                </Link>

                <Button
                  className="lingda-secondary-btn"
                  onClick={() =>
                    document.getElementById('features')?.scrollIntoView({
                      behavior: 'smooth',
                    })
                  }
                >
                  探索平台能力 <ArrowDownOutlined />
                </Button>
              </Space>

              <div style={{ marginTop: 32, color: C.secondary, fontSize: 13 }}>
                <CheckCircleOutlined style={{ color: '#26A69A' }} />
                {' '}模块化构建
                <span style={{ margin: '0 14px' }}>·</span>
                <CheckCircleOutlined style={{ color: '#26A69A' }} />
                {' '}灵活扩展
                <span style={{ margin: '0 14px' }}>·</span>
                <CheckCircleOutlined style={{ color: '#26A69A' }} />
                {' '}可视化编排
              </div>
            </div>

            {/* 产品界面示意图：纯前端展示，不代表真实运行数据 */}

            <div className="lingda-product">
              <div className="lingda-product-top">
                <span className="lingda-dot" />
                <span className="lingda-dot" />
                <span className="lingda-dot" />
                <Text type="secondary" style={{ fontSize: 11, marginLeft: 10 }}>
                  LingDa AI Workspace
                </Text>
              </div>

              <div className="lingda-product-body">
                <div className="lingda-product-sidebar">
                  {[
                    '工作台',
                    '智能对话',
                    'Agent',
                    '知识库',
                    '工作流',
                    '插件工具',
                  ].map((item, index) => (
                    <div
                      key={item}
                      className={
                        index === 2
                          ? 'lingda-side-item lingda-side-active'
                          : 'lingda-side-item'
                      }
                    >
                      {item}
                    </div>
                  ))}
                </div>

                <div className="lingda-product-main">
                  <div className="lingda-product-heading">
                    Agent 工作空间
                  </div>

                  <div className="lingda-product-card">
                    <div className="lingda-product-label">
                      AGENT CONFIGURATION
                    </div>
                    <div className="lingda-product-value">
                      智能业务助手
                    </div>
                    <div style={{ color: C.secondary, fontSize: 11, marginTop: 7 }}>
                      配置角色、模型与工具能力
                    </div>
                  </div>

                  <div className="lingda-product-card">
                    <div className="lingda-product-label">
                      KNOWLEDGE BASE
                    </div>
                    <div className="lingda-product-value">
                      企业知识库
                    </div>
                    <div className="lingda-product-progress">
                      <span />
                    </div>
                  </div>

                  <div className="lingda-product-card">
                    <div className="lingda-product-label">
                      WORKFLOW
                    </div>
                    <div className="lingda-product-value">
                      可视化流程编排
                    </div>
                    <div style={{ marginTop: 12, display: 'flex', gap: 6 }}>
                      {['输入', 'AI处理', '输出'].map((item) => (
                        <div
                          key={item}
                          style={{
                            flex: 1,
                            padding: '9px 2px',
                            textAlign: 'center',
                            fontSize: 10,
                            color: C.primary,
                            background: C.pale,
                            borderRadius: 6,
                          }}
                        >
                          {item}
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              </div>
            </div>

          </div>
        </section>

        {/* ==================== 3. 产品价值 ==================== */}

        <section className="lingda-value-strip">
          <div className="lingda-container">
            <Row gutter={[24, 20]}>
              {[
                ['模型管理', '统一接入与配置'],
                ['知识增强', '构建专属知识能力'],
                ['智能体构建', '定义 AI 角色与能力'],
                ['流程自动化', '连接复杂业务任务'],
              ].map(([title, desc]) => (
                <Col xs={12} md={6} key={title}>
                  <div className="lingda-value-item">
                    <strong>{title}</strong>
                    {desc}
                  </div>
                </Col>
              ))}
            </Row>
          </div>
        </section>

        {/* ==================== 4. 六大核心功能 ==================== */}

        <section id="features" className="lingda-section">
          <div className="lingda-container">

            <div className="lingda-section-title">
              <Tag color="blue">PLATFORM CAPABILITIES</Tag>
              <Title level={2}>一个平台，构建完整 AI 应用</Title>
              <Paragraph>
                从基础模型能力到上层业务应用，提供完整的 AI 构建工具链。
              </Paragraph>
            </div>

            <Row gutter={[24, 24]}>
              {modules.map((module) => (
                <Col xs={24} sm={12} lg={8} key={module.title}>
                  <Link
                    to={getModuleLink(module.link)}
                    style={{ display: 'block', height: '100%' }}
                  >
                    <Card
                      className="lingda-module-card"
                      bordered
                      bodyStyle={{ padding: 30 }}
                    >
                      <div className="lingda-icon">
                        {module.icon}
                      </div>

                      <Text
                        style={{
                          color: C.primary,
                          fontSize: 11,
                          letterSpacing: 1,
                        }}
                      >
                        {module.subtitle}
                      </Text>

                      <Title
                        level={4}
                        style={{
                          color: C.navy,
                          marginTop: 10,
                          marginBottom: 12,
                        }}
                      >
                        {module.title}
                      </Title>

                      <Paragraph
                        style={{
                          color: C.secondary,
                          lineHeight: 1.8,
                          minHeight: 52,
                        }}
                      >
                        {module.desc}
                      </Paragraph>

                      <Space wrap size={[6, 8]}>
                        {module.tags.map((tag) => (
                          <Tag key={tag}>{tag}</Tag>
                        ))}
                      </Space>

                      <div
                        style={{
                          marginTop: 24,
                          color: C.primary,
                          fontSize: 13,
                          fontWeight: 600,
                        }}
                      >
                        了解更多 <ArrowRightOutlined />
                      </div>
                    </Card>
                  </Link>
                </Col>
              ))}
            </Row>
          </div>
        </section>

        {/* ==================== 5. Agent 搭建流程 ==================== */}

        <section
          id="workflow"
          className="lingda-section"
          style={{ background: '#F5F9FE' }}
        >
          <div className="lingda-container">

            <div className="lingda-section-title">
              <Tag color="blue">HOW IT WORKS</Tag>
              <Title level={2}>从想法到 AI 应用，只需五个步骤</Title>
              <Paragraph>
                通过模块化能力组合，逐步构建属于自己的智能体应用。
              </Paragraph>
            </div>

            <Row gutter={[16, 24]} justify="center">
              {steps.map((step, index) => (
                <Col xs={24} sm={12} lg={Math.floor(24 / 5)} key={step.number}>
                  <div className="lingda-step">
                    <div className="lingda-step-number">
                      STEP {step.number}
                    </div>

                    <div className="lingda-step-icon">
                      {step.icon}
                    </div>

                    <Title
                      level={5}
                      style={{ color: C.navy, marginBottom: 12 }}
                    >
                      {step.title}
                    </Title>

                    <Paragraph
                      style={{
                        color: C.secondary,
                        fontSize: 13,
                        lineHeight: 1.8,
                      }}
                    >
                      {step.desc}
                    </Paragraph>

                    {index !== steps.length - 1 && (
                      <div
                        style={{
                          color: '#B6D7F5',
                          fontSize: 20,
                          display: 'none',
                        }}
                      >
                        →
                      </div>
                    )}
                  </div>
                </Col>
              ))}
            </Row>
          </div>
        </section>

        {/* ==================== 6. 应用场景 ==================== */}

        <section id="scenarios" className="lingda-section">
          <div className="lingda-container">

            <div className="lingda-section-title">
              <Tag color="blue">APPLICATION SCENARIOS</Tag>
              <Title level={2}>让 AI 走进真实业务场景</Title>
              <Paragraph>
                从知识管理到任务自动化，探索 AI Agent 的更多可能。
              </Paragraph>
            </div>

            <Row gutter={[24, 24]}>
              {scenarios.map((item) => (
                <Col xs={24} sm={12} key={item.title}>
                  <div className="lingda-scenario">
                    <div className="lingda-icon">
                      {item.icon}
                    </div>

                    <Tag color="processing">{item.tag}</Tag>

                    <Title
                      level={4}
                      style={{ color: C.navy, marginTop: 18 }}
                    >
                      {item.title}
                    </Title>

                    <Paragraph
                      style={{
                        color: C.secondary,
                        lineHeight: 1.9,
                        marginBottom: 0,
                      }}
                    >
                      {item.desc}
                    </Paragraph>
                  </div>
                </Col>
              ))}
            </Row>
          </div>
        </section>

        {/* ==================== 7. 平台优势 ==================== */}

        <section
          id="advantages"
          className="lingda-section"
          style={{ background: '#F5F9FE' }}
        >
          <div className="lingda-container">

            <div className="lingda-section-title">
              <Tag color="blue">WHY LINGDA</Tag>
              <Title level={2}>为 AI 应用构建而设计</Title>
              <Paragraph>
                让模型、知识、工具和工作流在统一平台中协同工作。
              </Paragraph>
            </div>

            <Row gutter={[24, 24]}>
              {advantages.map((item) => (
                <Col xs={24} sm={12} lg={6} key={item.title}>
                  <div className="lingda-advantage">
                    <div
                      style={{
                        fontSize: 28,
                        color: C.primary,
                        marginBottom: 20,
                      }}
                    >
                      {item.icon}
                    </div>

                    <Title
                      level={5}
                      style={{ color: C.navy }}
                    >
                      {item.title}
                    </Title>

                    <Paragraph
                      style={{
                        color: C.secondary,
                        lineHeight: 1.8,
                        marginBottom: 0,
                      }}
                    >
                      {item.desc}
                    </Paragraph>
                  </div>
                </Col>
              ))}
            </Row>
          </div>
        </section>

        {/* ==================== 8. 最终 CTA ==================== */}

        <section className="lingda-cta">
          <Tag color="blue">START BUILDING</Tag>

          <Title
            style={{
              color: C.navy,
              fontSize: 38,
              marginTop: 24,
              marginBottom: 20,
            }}
          >
            让你的 AI 创意，从这里开始
          </Title>

          <Paragraph
            style={{
              color: C.secondary,
              fontSize: 16,
              maxWidth: 620,
              margin: '0 auto 36px',
              lineHeight: 1.9,
            }}
          >
            无论是构建一个专属 Agent，还是打造完整的 AI 业务工作流，
            LingDa 都为你的创造提供基础能力。
          </Paragraph>

          <Link to={ctaLink}>
            <Button
              type="primary"
              size="large"
              className="lingda-primary-btn"
              style={{ height: 54, padding: '0 38px' }}
            >
              立即开启 AI 构建之旅 <ArrowRightOutlined />
            </Button>
          </Link>
        </section>

      </Content>

      {/* ==================== 9. 页脚 ==================== */}

      <Footer className="lingda-footer">
        <div
          style={{
            maxWidth: 1200,
            margin: '0 auto',
          }}
        >
          <Row gutter={[32, 32]} align="middle">
            <Col xs={24} md={12}>
              <LingDaLogo
                style={{
                  height: 46,
                  filter: 'brightness(0) invert(1)',
                }}
              />

              <Paragraph
                style={{
                  color: '#B8C9DA',
                  marginTop: 20,
                  maxWidth: 420,
                  lineHeight: 1.9,
                }}
              >
                LingDa — AI Agent Development Platform.
                让 AI 能力真正融入业务，让智能应用构建更加简单。
              </Paragraph>
            </Col>

            <Col xs={24} md={12}>
              <Row gutter={[16, 16]}>
                <Col span={12}>
                  <Text strong style={{ color: '#fff' }}>
                    产品功能
                  </Text>
                  <div style={{ marginTop: 18 }}>
                    {modules.slice(0, 3).map((item) => (
                      <div key={item.title} style={{ marginBottom: 12 }}>
                        <Link to={getModuleLink(item.link)}>
                          {item.title}
                        </Link>
                      </div>
                    ))}
                  </div>
                </Col>

                <Col span={12}>
                  <Text strong style={{ color: '#fff' }}>
                    开发能力
                  </Text>
                  <div style={{ marginTop: 18 }}>
                    {modules.slice(3).map((item) => (
                      <div key={item.title} style={{ marginBottom: 12 }}>
                        <Link to={getModuleLink(item.link)}>
                          {item.title}
                        </Link>
                      </div>
                    ))}
                  </div>
                </Col>
              </Row>
            </Col>
          </Row>

          <div
            style={{
              borderTop: '1px solid rgba(255,255,255,.13)',
              marginTop: 40,
              paddingTop: 24,
              textAlign: 'center',
              color: '#9FB3C8',
              fontSize: 13,
            }}
          >
            LingDa © {currentYear} Created by ZHUTAO TEAM
          </div>
        </div>
      </Footer>
    </Layout>
  );
};

export default AppFirstPage;
