// minicoze-web/src/pages/LoginPage.tsx
import { useEffect } from 'react';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { Form, Input, Button, Card, Typography, theme } from 'antd';
import { UserOutlined, LockOutlined } from '@ant-design/icons';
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

  return (
    <div
      style={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        background: token.colorBgLayout
      }}
    >
      <Card
        style={{
          width: 400,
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
  );
}
