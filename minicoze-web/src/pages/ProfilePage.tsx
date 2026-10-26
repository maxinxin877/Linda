// minicoze-web/src/pages/ProfilePage.tsx
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Avatar,
  Button,
  Card,
  Descriptions,
  Form,
  Input,
  Modal,
  Space,
  Typography,
  theme
} from 'antd';
import {
  UserOutlined,
  LogoutOutlined,
  LockOutlined,
  EditOutlined,
  SaveOutlined
} from '@ant-design/icons';
import { useAuthStore } from '../store';
import { message } from '../utils/message';

const { Title, Text } = Typography;

export default function ProfilePage() {
  const navigate = useNavigate();
  const { user, logout, updateProfile, changePassword } = useAuthStore();
  const { token } = theme.useToken();

  const [editing, setEditing] = useState(false);
  const [editForm] = Form.useForm();
  const [pwdForm] = Form.useForm();
  const [pwdModalOpen, setPwdModalOpen] = useState(false);
  const [loading, setLoading] = useState(false);

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  const startEditing = () => {
    editForm.setFieldsValue({
      nickname: user?.nickname || '',
      avatar: user?.avatar || ''
    });
    setEditing(true);
  };

  const saveProfile = async (values: { nickname: string; avatar: string }) => {
    setLoading(true);
    try {
      await updateProfile({
        nickname: values.nickname,
        avatar: values.avatar
      });
      message.success('个人信息已更新');
      setEditing(false);
    } catch {
      // 错误已在 request 拦截器中提示
    } finally {
      setLoading(false);
    }
  };

  const submitChangePassword = async (values: {
    oldPassword: string;
    newPassword: string;
    confirmPassword: string;
  }) => {
    if (values.newPassword !== values.confirmPassword) {
      message.error('两次输入的新密码不一致');
      return;
    }
    setLoading(true);
    try {
      await changePassword(values);
      message.success('密码已修改，请重新登录');
      pwdForm.resetFields();
      setPwdModalOpen(false);
      // 修改密码后建议重新登录
      setTimeout(() => {
        logout();
        navigate('/login');
      }, 1500);
    } catch {
      // 错误已在 request 拦截器中提示
    } finally {
      setLoading(false);
    }
  };

  if (!user) {
    return (
      <Card>
        <Title level={4}>个人中心</Title>
        <p>未获取到用户信息，请重新登录。</p>
        <Button type="primary" onClick={() => navigate('/login')}>
          去登录
        </Button>
      </Card>
    );
  }

  return (
    <Card>
      <div style={{ display: 'flex', alignItems: 'center', gap: 16, marginBottom: 24 }}>
        <Avatar size={64} src={user.avatar} icon={<UserOutlined />} />
        <div style={{ flex: 1 }}>
          <Title level={4} style={{ margin: 0 }}>
            {user.nickname || user.username || user.email}
          </Title>
          <Text type="secondary">{user.email}</Text>
        </div>
        <Button
          type="primary"
          icon={<EditOutlined />}
          onClick={startEditing}
          disabled={editing}
        >
          编辑资料
        </Button>
      </div>

      {!editing ? (
        <Descriptions bordered column={1}>
          <Descriptions.Item label="用户 ID">{user.id}</Descriptions.Item>
          <Descriptions.Item label="用户名">{user.username || '—'}</Descriptions.Item>
          <Descriptions.Item label="昵称">{user.nickname || '—'}</Descriptions.Item>
          <Descriptions.Item label="邮箱">{user.email || '—'}</Descriptions.Item>
          <Descriptions.Item label="头像 URL">
            {user.avatar ? (
              <Text copyable>{user.avatar}</Text>
            ) : (
              '—'
            )}
          </Descriptions.Item>
          <Descriptions.Item label="工作空间">
            {user.workspace ? `${user.workspace.name}（ID: ${user.workspace.id}）` : '—'}
          </Descriptions.Item>
          <Descriptions.Item label="注册时间">{user.createdAt || '—'}</Descriptions.Item>
        </Descriptions>
      ) : (
        <Form
          form={editForm}
          layout="vertical"
          onFinish={saveProfile}
          initialValues={{
            nickname: user.nickname || '',
            avatar: user.avatar || ''
          }}
        >
          <Form.Item
            label="昵称"
            name="nickname"
            rules={[{ max: 128, message: '昵称不能超过 128 字符' }]}
          >
            <Input placeholder="请输入昵称" />
          </Form.Item>
          <Form.Item
            label="头像 URL"
            name="avatar"
            rules={[{ max: 512, message: '头像 URL 不能超过 512 字符' }]}
          >
            <Input placeholder="https://example.com/avatar.png" />
          </Form.Item>
          <Form.Item>
            <Space>
              <Button type="primary" htmlType="submit" icon={<SaveOutlined />} loading={loading}>
                保存
              </Button>
              <Button onClick={() => setEditing(false)}>取消</Button>
            </Space>
          </Form.Item>
        </Form>
      )}

      <div style={{ marginTop: 24, display: 'flex', gap: 12 }}>
        <Button
          icon={<LockOutlined />}
          onClick={() => setPwdModalOpen(true)}
        >
          修改密码
        </Button>
        <Button
          type="primary"
          icon={<LogoutOutlined />}
          onClick={handleLogout}
        >
          退出登录
        </Button>
      </div>

      <Modal
        title="修改密码"
        open={pwdModalOpen}
        onCancel={() => {
          setPwdModalOpen(false);
          pwdForm.resetFields();
        }}
        footer={null}
        destroyOnClose
      >
        <Form
          form={pwdForm}
          layout="vertical"
          onFinish={submitChangePassword}
        >
          <Form.Item
            label="旧密码"
            name="oldPassword"
            rules={[{ required: true, message: '请输入旧密码' }]}
          >
            <Input.Password placeholder="请输入旧密码" />
          </Form.Item>
          <Form.Item
            label="新密码"
            name="newPassword"
            rules={[
              { required: true, message: '请输入新密码' },
              { min: 8, message: '新密码长度不能少于 8 位' }
            ]}
          >
            <Input.Password placeholder="请输入新密码" />
          </Form.Item>
          <Form.Item
            label="确认新密码"
            name="confirmPassword"
            rules={[
              { required: true, message: '请再次输入新密码' },
              ({ getFieldValue }) => ({
                validator(_, value) {
                  if (!value || getFieldValue('newPassword') === value) {
                    return Promise.resolve();
                  }
                  return Promise.reject(new Error('两次输入的密码不一致'));
                }
              })
            ]}
          >
            <Input.Password placeholder="请再次输入新密码" />
          </Form.Item>
          <Form.Item>
            <Button type="primary" htmlType="submit" block loading={loading}>
              确认修改
            </Button>
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  );
}
