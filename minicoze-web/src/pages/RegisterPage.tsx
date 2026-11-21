// minicoze-web/src/pages/RegisterPage.tsx
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { Form, Input, Button, Typography } from 'antd';
import { UserOutlined, LockOutlined, MailOutlined } from '@ant-design/icons';
import AuthPageShell from '../components/AuthPageShell';
import { useAuthStore } from '../store';
import OAuthLoginButtons from '../components/OAuthLoginButtons';
import type { RegisterRequest } from '../types/auth';

const { Text } = Typography;

export default function RegisterPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const [form] = Form.useForm();
  const { register, isLoading } = useAuthStore();

  const handleSubmit = async (values: RegisterRequest) => {
    try {
      await register(values);
      const redirect = searchParams.get('redirect') || '/app';
      navigate(redirect);
    } catch (error) {
      console.error('注册失败', error);
    }
  };

  return (
    <AuthPageShell cardTitle="灵搭 LingDa" cardSubtitle="创建新账号">
      <Form
        form={form}
        name="register"
        size="large"
        onFinish={handleSubmit}
        autoComplete="off"
      >
        <Form.Item
          name="email"
          rules={[
            { required: true, message: '请输入邮箱' },
            { type: 'email', message: '请输入有效的邮箱地址' }
          ]}
        >
          <Input
            prefix={<MailOutlined />}
            placeholder="邮箱"
            autoComplete="email"
          />
        </Form.Item>

        <Form.Item
          name="nickname"
          rules={[{ required: false, message: '请输入昵称' }]}
        >
          <Input
            prefix={<UserOutlined />}
            placeholder="昵称（可选）"
          />
        </Form.Item>

        <Form.Item
          name="password"
          rules={[
            { required: true, message: '请输入密码' },
            { min: 8, message: '密码至少 8 位' }
          ]}
        >
          <Input.Password
            prefix={<LockOutlined />}
            placeholder="密码"
            autoComplete="new-password"
          />
        </Form.Item>

        <Form.Item
          name="confirmPassword"
          dependencies={['password']}
          rules={[
            { required: true, message: '请确认密码' },
            ({ getFieldValue }) => ({
              validator(_, value) {
                if (!value || getFieldValue('password') === value) {
                  return Promise.resolve();
                }
                return Promise.reject(new Error('两次输入的密码不一致'));
              }
            })
          ]}
        >
          <Input.Password
            prefix={<LockOutlined />}
            placeholder="确认密码"
            autoComplete="new-password"
          />
        </Form.Item>

        <Form.Item>
          <Button type="primary" htmlType="submit" loading={isLoading} style={{ width: '100%' }}>
            注册
          </Button>
        </Form.Item>

        <div style={{ textAlign: 'center' }}>
          <Text>
            已有账号？<Link to="/login">立即登录</Link>
          </Text>
        </div>

        <OAuthLoginButtons />
      </Form>
    </AuthPageShell>
  );
}
