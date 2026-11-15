// minicoze-web/src/pages/LoginPage.tsx
import { Fragment, useEffect } from 'react';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { Form, Input, Button, Card, Typography, Grid, theme } from 'antd';
import { UserOutlined, LockOutlined } from '@ant-design/icons';
import MiniCozeLogo from '../assets/miniCoze-logo.svg?react';
import loginHeroBg from '../assets/login-hero.svg';
import { useAuthStore } from '../store';
import OAuthLoginButtons from '../components/OAuthLoginButtons';
import { message } from '../utils/message';
import { getLastLoginEmail } from '../utils/token';
import type { LoginRequest } from '../types/auth';

const { Title, Text } = Typography;

export default function LoginPage() {
  const navigate = useNavigate();
  const [form] = Form.useForm();
  const [searchParams] = useSearchParams();
  const { login, isLoading } = useAuthStore();
  const { token } = theme.useToken();
  const screens = Grid.useBreakpoint();

  useEffect(() => {
    const error = searchParams.get('error');
    if (error) {
      // searchParams.get() 已解码一次，不能再 decodeURIComponent：
      // 文案含裸 % 时（如 "100%"、GitHub 的 error_description）会抛 URIError 把页面搞白
      // 使用全局 message 代理（由 main.tsx 注入 AntD App 实例）
      message.error(error);
    }

    const lastEmail = getLastLoginEmail();
    form.setFieldsValue({
      email: lastEmail || '',
      // 每次进入登录页都清空密码；邮箱由 localStorage 回填，密码从不保存在前端
      password: ''
    });

    // 兜底：如果浏览器自动填充了密码，再清一次 DOM 上的真实值
    const passwordInput = document.querySelector<HTMLInputElement>('input[type="password"]');
    if (passwordInput && passwordInput.value) {
      passwordInput.value = '';
    }
  }, [searchParams, form]);

  const handleSubmit = async (values: LoginRequest) => {
    try {
      await login(values);
      const redirect = searchParams.get('redirect') || '/app';
      navigate(redirect);
    } catch (error) {
      // 错误提示已经在 request.ts / api/auth.ts 里处理
      console.error('登录失败', error);
    }
  };

  // 窄屏（<768）没有左半屏：手机上整屏只留表单，不为品牌图把卡片挤下去
  const showBrandPanel = !!screens.md;

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        /*
         * 整屏铺一张横版背景图（assets/login-hero.svg），不是只铺左半屏：
         * 左右本来就是同一张图，才不存在中间那条接缝。
         * 这里必须用 backgroundColor 长写法 —— 写 background 简写会把
         * 同一对象里的 backgroundImage 整体覆盖掉，图直接不显示。
         */
        backgroundColor: token.colorBgLayout,
        backgroundImage: `url(${loginHeroBg})`,
        backgroundSize: 'cover',
        backgroundPosition: 'center',
        backgroundRepeat: 'no-repeat'
      }}
    >
      {showBrandPanel && <BrandPanel />}

      <div
        style={{
          flex: 1,
          minWidth: 0,
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'center',
          padding: '32px 24px'
        }}
      >
        <Card
          style={{
            width: 400,
            maxWidth: '100%',
            boxShadow: token.boxShadowSecondary
          }}
        >
          <div style={{ textAlign: 'center', marginBottom: 24 }}>
            <Title level={3} style={{ margin: 0 }}>miniCoze</Title>
            <Text type="secondary">登录你的账号</Text>
          </div>

          <Form
            form={form}
            name="login"
            size="large"
            onFinish={handleSubmit}
          >
            <Form.Item
              name="email"
              rules={[
                { required: true, message: '请输入邮箱' },
                { type: 'email', message: '请输入有效的邮箱地址' }
              ]}
            >
              <Input
                prefix={<UserOutlined />}
                placeholder="邮箱"
                // 邮箱由我们自己从 localStorage 回填，不需要浏览器自动填充
                autoComplete="off"
              />
            </Form.Item>

            <Form.Item
              name="password"
              rules={[{ required: true, message: '请输入密码' }]}
            >
              <Input.Password
                prefix={<LockOutlined />}
                placeholder="密码"
                // 用 new-password 阻止浏览器在登录页自动填入已保存的密码
                autoComplete="new-password"
              />
            </Form.Item>

            <Form.Item>
              <Button type="primary" htmlType="submit" loading={isLoading} style={{ width: '100%' }}>
                登录
              </Button>
            </Form.Item>

            <div style={{ marginBottom: 16, textAlign: 'center' }}>
              <Text type="secondary">还没有账号？</Text>
              <Link to="/register" style={{ marginLeft: 4 }}>
                立即注册
              </Link>
            </div>

            <OAuthLoginButtons />
          </Form>
        </Card>
      </div>
    </div>
  );
}

const BRAND_TITLE = 'Welcome to miniCoze';
const BRAND_SLOGAN = '专为创造者打造的「智能体工坊」，让想象与 AI 并进，让搭建充满「乐趣」与「惊喜」';

/** 逐字浮现的节拍（ms）：标题 36ms 一个字，中文比英文密所以 slogan 走 18ms，两行之间停 220ms */
const TITLE_CHAR_STEP = 36;
const SLOGAN_CHAR_STEP = 18;
const SLOGAN_START_DELAY = BRAND_TITLE.length * TITLE_CHAR_STEP + 220;

/*
 * 左半屏的文案层 —— 它自己没有背景，铺的是外层那张整屏图。
 *
 * 图里纽扣脸在 x=360/1440、y=585 那一块，文案靠上放才不会压住它。
 * 11vh 的顶边距留出的余量实测是：1366x768 空 27px、1440x900 空 75px、1920x1080 空 129px，
 * 其中 1366x768 最紧，往下加 padding 或把脸往上挪都会贴上文案底边。
 *
 * 文字用固定色值不跟深色主题：背景图本身永远浅粉，深色模式下换成浅色字会看不清。
 */
function BrandPanel() {
  return (
    <div
      style={{
        width: '50%',
        minWidth: 360,
        boxSizing: 'border-box',
        padding: '11vh 48px 0',
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        textAlign: 'center'
      }}
    >
      <MiniCozeLogo style={{ width: 248, height: 83 }} />
      <Title
        level={1}
        style={{
          margin: '32px 0 12px',
          fontSize: 40,
          color: '#8f3f66',
          textShadow: '0 1px 0 rgba(255, 255, 255, 0.7)'
        }}
      >
        <RevealText text={BRAND_TITLE} step={TITLE_CHAR_STEP} startDelay={0} />
      </Title>
      <Text style={{ fontSize: 16, color: '#7c6f77', maxWidth: 420 }}>
        <RevealText text={BRAND_SLOGAN} step={SLOGAN_CHAR_STEP} startDelay={SLOGAN_START_DELAY} />
      </Text>
    </div>
  );
}

/*
 * 逐字浮现：每个字一个 span，animation-delay 按它在原句里的位置递增。
 *
 * 为什么要先按空格切成词、再在词内部拆字：inline-block 的 span 是一个个原子块，
 * 行与行的断点会落在任意两个字母之间，窄一点的窗口上 Welcome 会被从单词中间劈开。
 * 词外面套一层 nowrap 的 span，断行就只发生在空格处。
 * 空格本身不渲染成真字符（会被折叠成 0 宽），用 \u00A0 顶位，并跟着它后面那个字一起出场。
 *
 * key 用字符在原句里的下标：文案是写死的常量，不增删不重排，下标就是稳定身份。
 */
function RevealText({ text, step, startDelay }: { text: string; step: number; startDelay: number }) {
  const words: { ch: string; i: number }[][] = [];
  let current: { ch: string; i: number }[] = [];
  Array.from(text).forEach((ch, i) => {
    if (ch === ' ') {
      if (current.length) words.push(current);
      current = [];
      return;
    }
    current.push({ ch, i });
  });
  if (current.length) words.push(current);

  return (
    <>
      {words.map((word, wi) => (
        <Fragment key={wi}>
          {wi > 0 && (
            <span
              key={`space-${word[0].i}`}
              className="login-reveal-char"
              style={{ animationDelay: `${startDelay + (word[0].i - 1) * step}ms` }}
            >
              {'\u00A0'}
            </span>
          )}
          <span style={{ display: 'inline-block', whiteSpace: 'nowrap' }}>
            {word.map(({ ch, i }) => (
              <span key={i} className="login-reveal-char" style={{ animationDelay: `${startDelay + i * step}ms` }}>
                {ch}
              </span>
            ))}
          </span>
        </Fragment>
      ))}
    </>
  );
}
