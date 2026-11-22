// minicoze-web/src/components/plugin/CreatePluginModal.tsx
import { useState } from 'react';
import { Alert, Button, Form, Input, Modal, Space, Upload, theme } from 'antd';
import { createPlugin } from '../../api/plugin';
import type { CreatePluginRequest, PluginDetailVO } from '../../types/plugin';
import { errorTextOf } from '../../utils/errorType';
import { message } from '../../utils/message';

/** 图标边长上限：卡片上只画 40px、详情页 56px，256 足够清晰又能把 base64 压在几万字符内 */
const ICON_MAX_EDGE = 256;
/**
 * base64 长度上限，与个人中心头像的 avatar 字段同一档。
 * 后端 CreatePluginRequestDTO 的 icon 上没有 @Size，拦不住超长串，只能前端自己限；
 * 而且 GET /plugins 会把这一列整串带回来，不限长度就等于把插件列表的响应体按图片数量放大。
 */
const ICON_MAX_LENGTH = 200000;

/**
 * 本地图片 → 256×256 JPEG base64，做法与 ProfilePage 的 toAvatarDataUrl 一致。
 * 从原图正中取一块正方形再缩放，避免拉伸变形；导出 JPEG 而不是 PNG，照片类体积小一个数量级。
 */
async function toIconDataUrl(file: File): Promise<string> {
  const bitmap = await createImageBitmap(file);
  // 裁剪边长与画布边长必须分开算。合成一个 min(w, h, 256) 的话，2000×1500 的图
  // 只会取正中 256×256 个像素再原样画出来 —— 用户看到的是放大十几倍的一小块，像传错了图。
  const crop = Math.min(bitmap.width, bitmap.height);
  const size = Math.min(crop, ICON_MAX_EDGE);
  const canvas = document.createElement('canvas');
  canvas.width = size;
  canvas.height = size;
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('当前浏览器不支持 canvas');
  // JPEG 不带透明通道，不先铺白底的话透明 PNG 图标会整块变黑
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, size, size);
  ctx.drawImage(bitmap, (bitmap.width - crop) / 2, (bitmap.height - crop) / 2, crop, crop, 0, 0, size, size);
  bitmap.close();
  return canvas.toDataURL('image/jpeg', 0.82);
}

interface CreatePluginModalProps {
  open: boolean;
  onClose: () => void;
  onCreated: (detail: PluginDetailVO) => void;
}

function CreatePluginModal({ open, onClose, onCreated }: CreatePluginModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<CreatePluginRequest>();
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  const submit = async () => {
    // 校验交给 AntD，这里只管发请求
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      onCreated(await createPlugin(values));
    } catch (error: unknown) {
      // 编码重复返回 409，toast 由拦截器弹，这里补一条内联原因方便她照着改
      setFailure(errorTextOf(error, '创建插件失败'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title="新建插件"
      open={open}
      onCancel={onClose}
      destroyOnClose
      footer={[
        <Button key="cancel" onClick={onClose}>
          取消
        </Button>,
        <Button key="submit" type="primary" loading={submitting} onClick={submit}>
          创建
        </Button>
      ]}
    >
      <Form form={form} layout="vertical" style={{ marginTop: token.marginMD }}>
        <Form.Item
          label="插件名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入插件名称' },
            { max: 50, message: '名称不能超过 50 字符' }
          ]}
        >
          <Input placeholder="例如：天气查询" />
        </Form.Item>
        <Form.Item
          label="插件编码"
          name="code"
          extra="全局唯一，同时作为工具命名前缀；建议小写字母加下划线，创建后不可修改"
          rules={[
            { required: true, whitespace: true, message: '请输入插件编码' },
            { max: 64, message: '编码不能超过 64 字符' }
          ]}
        >
          <Input placeholder="例如：weather_query" />
        </Form.Item>
        <Form.Item
          label="描述"
          name="description"
          rules={[{ max: 500, message: '描述不能超过 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="这个插件能做什么" />
        </Form.Item>
        <Form.Item
          label="图标"
          name="icon"
          extra="选一张本地图片作为插件图标；不选则按插件编码自动配一个内置图标"
        >
          <PluginIconUploader />
        </Form.Item>
      </Form>

      {failure && (
        <Alert type="error" showIcon message="创建失败" description={failure} />
      )}
    </Modal>
  );
}

/**
 * 图标选择，受 antd Form 控制的受控组件：value / onChange 由 Form.Item 注入。
 *
 * 不发任何上传请求：beforeUpload 返回 false 拦掉 antd 自己的上传行为，
 * 图片在浏览器里就地压成 base64 存进表单，与个人中心改头像那条路一致。
 * 这样就不依赖对象存储的凭据，代价是这一列存的是图片本体，
 * 所以边长和字符数都要压住，且建完之后列表接口的响应体会跟着变大。
 */
function PluginIconUploader({
  value,
  onChange
}: {
  value?: string;
  onChange?: (value?: string) => void;
}) {
  const [picking, setPicking] = useState(false);

  const pick = async (file: File) => {
    if (!file.type.startsWith('image/')) {
      message.error('只能选择图片文件');
      return;
    }
    setPicking(true);
    try {
      const dataUrl = await toIconDataUrl(file);
      if (dataUrl.length > ICON_MAX_LENGTH) {
        message.error('这张图压缩后仍超出上限，请换一张小一点的');
        return;
      }
      onChange?.(dataUrl);
    } catch {
      message.error('读取图片失败，请换一张试试');
    } finally {
      setPicking(false);
    }
  };

  return (
    <Space size={12} align="center" wrap>
      {value ? (
        <img
          src={value}
          alt="图标预览"
          style={{
            width: 40,
            height: 40,
            borderRadius: 8,
            objectFit: 'cover',
            border: '1px solid var(--line-default, #edeff3)'
          }}
        />
      ) : (
        <span
          style={{
            width: 40,
            height: 40,
            borderRadius: 8,
            border: '1px dashed var(--line-default, #edeff3)',
            display: 'inline-flex',
            alignItems: 'center',
            justifyContent: 'center',
            fontSize: 12,
            color: 'var(--text-secondary, #7c6f77)'
          }}
        >
          无
        </span>
      )}

      <Upload
        accept="image/*"
        maxCount={1}
        showUploadList={false}
        beforeUpload={(file) => {
          void pick(file);
          return false;
        }}
      >
        <Button size="small" loading={picking}>
          {value ? '重新选择' : '选择本地图片'}
        </Button>
      </Upload>

      {value ? (
        <Button type="link" size="small" onClick={() => onChange?.(undefined)}>
          清除
        </Button>
      ) : (
        <span style={{ fontSize: 12, color: 'var(--text-secondary, #7c6f77)' }}>
          支持 JPG / PNG，自动裁成正方形
        </span>
      )}
    </Space>
  );
}

export default CreatePluginModal;
