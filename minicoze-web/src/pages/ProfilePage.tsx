// minicoze-web/src/pages/ProfilePage.tsx
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Avatar, Button, Form, Input, Modal, Upload } from 'antd';
import {
  UserOutlined,
  LogoutOutlined,
  LockOutlined,
  CameraOutlined,
  ArrowLeftOutlined
} from '@ant-design/icons';
import { useAuthStore } from '../store';
import { message } from '../utils/message';
import '../styles/ProfilePage.css';

/**
 * 后端 createdAt 是不带时区后缀的本地时间 ISO 串（如 2026-11-05T23:17:59.826153），
 * 直接塞给 Date 会按本地时区解析，正好对；显示到分钟就够，微秒没有阅读价值。
 * 解析不出来就原样返回，不拿「—」盖掉真实数据。
 */
function formatDateTime(value?: string): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  const pad = (n: number) => String(n).padStart(2, '0');
  return (
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ` +
    `${pad(date.getHours())}:${pad(date.getMinutes())}`
  );
}

/**
 * 注册天数。
 *
 * 这是页面上唯一一个「算出来」的信息，而且用的是真实数据（createdAt），
 * 不是编的指标。用户看到「加入 9 天」比看到一串时间戳更有实感。
 */
function daysSince(value?: string): number | null {
  if (!value) return null;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return null;
  const diff = Date.now() - date.getTime();
  if (diff < 0) return null;
  return Math.floor(diff / 86_400_000);
}

/** 头像边长上限：圆形头像框最大也就 96px，256 足够清晰又能把 base64 压在几万字符内 */
const AVATAR_MAX_EDGE = 256;
/** 与后端 UpdateProfileRequestDTO 的 @Size(max = 200000) 对齐 */
const AVATAR_MAX_LENGTH = 200000;

/**
 * 本地图片 → 256×256 JPEG base64。
 * 从原图正中取一块正方形再缩放，避免拉伸变形；导出 JPEG 而不是 PNG，
 * 照片类图片 JPEG 体积小一个数量级。
 */
async function toAvatarDataUrl(file: File): Promise<string> {
  const bitmap = await createImageBitmap(file);
  const edge = Math.min(bitmap.width, bitmap.height, AVATAR_MAX_EDGE);
  const canvas = document.createElement('canvas');
  canvas.width = edge;
  canvas.height = edge;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('当前浏览器不支持 canvas');
  ctx.drawImage(bitmap, (bitmap.width - edge) / 2, (bitmap.height - edge) / 2, edge, edge, 0, 0, edge, edge);
  bitmap.close();
  return canvas.toDataURL('image/jpeg', 0.82);
}

/** ROLE_USER → 普通用户。后端角色名是 CODE 风格，直接展示对用户没有意义 */
function describeRole(authorities?: string[]): string {
  if (!authorities?.length) return '普通用户';
  const roles = authorities
    .map((item) => item.replace(/^ROLE_/, ''))
    .map((code) => (code === 'ADMIN' ? '管理员' : code === 'USER' ? '普通用户' : code));
  return roles.join('、');
}

export default function ProfilePage() {
  const navigate = useNavigate();
  const { user, logout, updateProfile, changePassword } = useAuthStore();

  const [editOpen, setEditOpen] = useState(false);
  const [editForm] = Form.useForm();
  const [pwdForm] = Form.useForm();
  const [pwdModalOpen, setPwdModalOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const avatarUrl = Form.useWatch('avatar', editForm);
  const [avatarPicking, setAvatarPicking] = useState(false);

  const pickAvatar = async (file: File) => {
    if (!file.type.startsWith('image/')) {
      message.error('只能选择图片文件');
      return;
    }
    setAvatarPicking(true);
    try {
      const dataUrl = await toAvatarDataUrl(file);
      if (dataUrl.length > AVATAR_MAX_LENGTH) {
        message.error('这张图压缩后仍超出上限，请换一张小一点的');
        return;
      }
      editForm.setFieldValue('avatar', dataUrl);
    } catch {
      message.error('读取图片失败，请换一张试试');
    } finally {
      setAvatarPicking(false);
    }
  };

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  const openEdit = () => {
    editForm.setFieldsValue({
      nickname: user?.nickname || '',
      avatar: user?.avatar || ''
    });
    setEditOpen(true);
  };

  const saveProfile = async (values: { nickname: string; avatar: string }) => {
    setLoading(true);
    try {
      await updateProfile({
        nickname: values.nickname,
        avatar: values.avatar
      });
      message.success('个人信息已更新');
      setEditOpen(false);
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
      // 改密后旧 token 已失效，主动退出比让用户撞到 401 更清楚
      setTimeout(async () => {
        await logout();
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
      <div className="profile-page">
        <div className="profile-empty">
          <p className="profile-empty__title">没有取到账号信息</p>
          <p className="profile-empty__hint">登录状态可能已过期，重新登录后就能看到这里。</p>
          <Button type="primary" onClick={() => navigate('/login')}>
            去登录
          </Button>
        </div>
      </div>
    );
  }

  const displayName = user.nickname || user.username || user.email;
  const joinedDays = daysSince(user.createdAt);

  return (
    <div className="profile-page">
      <header className="profile-head">
        <button type="button" className="profile-back" onClick={() => navigate('/app/home')}>
          <ArrowLeftOutlined />
          返回
        </button>
      </header>

      <div className="profile-grid">
        {/* 身份区：整页唯一的视觉重心 */}
        <section className="profile-identity" aria-label="账号身份">
          <div className="profile-avatar">
            <Avatar size={96} src={user.avatar} icon={<UserOutlined />} />
          </div>
          <h1 className="profile-name" title={displayName}>
            {displayName}
          </h1>
          <p className="profile-email" title={user.email}>
            {user.email}
          </p>
          <span className="profile-role">{describeRole(user.authorities)}</span>

          <Button
            type="primary"
            icon={<CameraOutlined />}
            className="profile-edit-btn"
            onClick={openEdit}
          >
            编辑资料
          </Button>
        </section>

        <div className="profile-panels">
          <section className="profile-panel" aria-label="账户信息">
            <h2 className="profile-panel__title">账户信息</h2>
            <dl className="profile-rows">
              <div className="profile-row">
                <dt>昵称</dt>
                <dd>{user.nickname || '未设置'}</dd>
              </div>
              <div className="profile-row">
                <dt>邮箱</dt>
                <dd>{user.email || '—'}</dd>
              </div>
              <div className="profile-row">
                <dt>用户名</dt>
                <dd>{user.username || '—'}</dd>
              </div>
              <div className="profile-row">
                <dt>角色</dt>
                <dd>{describeRole(user.authorities)}</dd>
              </div>
              <div className="profile-row">
                <dt>注册时间</dt>
                <dd>
                  {formatDateTime(user.createdAt)}
                  {joinedDays !== null && (
                    <span className="profile-row__aside">
                      {joinedDays === 0 ? '今天加入' : `已加入 ${joinedDays} 天`}
                    </span>
                  )}
                </dd>
              </div>
            </dl>
          </section>

          <section className="profile-panel" aria-label="安全设置">
            <h2 className="profile-panel__title">安全</h2>
            <div className="profile-action">
              <div className="profile-action__text">
                <span className="profile-action__label">登录密码</span>
                <span className="profile-action__hint">修改后需要用新密码重新登录</span>
              </div>
              <Button icon={<LockOutlined />} onClick={() => setPwdModalOpen(true)}>
                修改密码
              </Button>
            </div>
          </section>

          {/*
            退出登录刻意做成弱样式：它是低频且带破坏性的动作，
            和「编辑资料」抢同样的粉色主按钮会让用户误点。
          */}
          <section className="profile-panel profile-panel--quiet" aria-label="退出登录">
            <div className="profile-action">
              <div className="profile-action__text">
                <span className="profile-action__label">退出登录</span>
                <span className="profile-action__hint">当前设备上的会话将立即结束</span>
              </div>
              <Button danger icon={<LogoutOutlined />} onClick={() => void handleLogout()}>
                退出登录
              </Button>
            </div>
          </section>
        </div>
      </div>

      <Modal
        title="编辑资料"
        open={editOpen}
        onCancel={() => setEditOpen(false)}
        onOk={() => editForm.submit()}
        okText="保存"
        cancelText="取消"
        okButtonProps={{ loading }}
        destroyOnClose
      >
        <Form form={editForm} layout="vertical" onFinish={saveProfile}>
          <Form.Item label="头像">
            <div className="profile-avatar-picker">
              <Avatar size={64} src={avatarUrl || undefined} icon={<UserOutlined />} />
              <div className="profile-avatar-picker__actions">
                <Upload
                  accept="image/*"
                  maxCount={1}
                  showUploadList={false}
                  beforeUpload={(file) => {
                    void pickAvatar(file);
                    return false;
                  }}
                >
                  <Button size="small" loading={avatarPicking}>
                    选择本地照片
                  </Button>
                </Upload>
                {avatarUrl ? (
                  <Button size="small" type="text" onClick={() => editForm.setFieldValue('avatar', '')}>
                    清除
                  </Button>
                ) : (
                  <span className="profile-avatar-picker__hint">支持 JPG / PNG，自动裁成正方形</span>
                )}
              </div>
            </div>
          </Form.Item>
          <Form.Item
            label="昵称"
            name="nickname"
            rules={[
              // 后端会拒绝空白昵称（40000），这里先拦住，别等提交后才报错
              { required: true, whitespace: true, message: '昵称不能为空' },
              { max: 128, message: '昵称不能超过 128 字符' }
            ]}
          >
            <Input placeholder="请输入昵称" />
          </Form.Item>
          <Form.Item
            name="avatar"
            hidden
            rules={[{ max: AVATAR_MAX_LENGTH, message: '头像内容不能超过 200000 字符' }]}
          >
            <Input />
          </Form.Item>
        </Form>
      </Modal>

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
        <Form form={pwdForm} layout="vertical" onFinish={submitChangePassword}>
          <Form.Item label="旧密码" name="oldPassword" rules={[{ required: true, message: '请输入旧密码' }]}>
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
    </div>
  );
}
