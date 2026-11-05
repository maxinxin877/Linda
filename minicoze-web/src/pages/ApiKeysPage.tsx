// minicoze-web/src/pages/ApiKeysPage.tsx
// API Key 管理页：列表（脱敏）/ 新建 / 编辑（改名+改配额）/ 轮换 / 撤销。
// 覆盖后端 6 个接口：list / create / detail(未用，列表字段够) / patch / delete / rotate
//
// 遵循的三份规范：
//   《MiniCoze UI 设计规范》        —— 不写死颜色，颜色一律取 theme token
//   《MiniCoze 公共组件库清单》      —— Table 每页 10 条、操作列 fixed right、Tag 语义色、按钮/弹窗文案字数
//   《MiniCoze 通用状态反馈规范》    —— 删除二次确认文案、成功/失败 toast 统一走 utils/message
import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  Button,
  Form,
  Input,
  InputNumber,
  Modal,
  Space,
  Table,
  Tag,
  Typography,
  theme
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ApiOutlined } from '@ant-design/icons';
import {
  createApiKey,
  listApiKeys,
  revokeApiKey,
  rotateApiKey,
  updateApiKey
} from '../api/apiKey';
import type { ApiKeyVO } from '../types/apiKey';
import { showError, showSuccess } from '../utils/message';

/** 组件库清单 §4：表格必须分页，默认每页 10 条 */
const PAGE_SIZE = 10;

interface CreateForm {
  name?: string;
  qpsLimit?: number;
  dailyLimit?: number;
}

export default function ApiKeysPage() {
  const { token } = theme.useToken();
  const [modal, modalContextHolder] = Modal.useModal();

  const [rows, setRows] = useState<ApiKeyVO[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(false);

  const [createOpen, setCreateOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [form] = Form.useForm<CreateForm>();

  /** 明文只在创建/轮换的响应里出现一次，用弹窗立即展示 */
  const [secret, setSecret] = useState<string | null>(null);

  /** 编辑（PATCH：改名 / 改配额），不产生新 secret */
  const [editing, setEditing] = useState<ApiKeyVO | null>(null);
  const [saving, setSaving] = useState(false);
  const [editForm] = Form.useForm<CreateForm>();

  const reload = useCallback(async () => {
    setLoading(true);
    try {
      const data = await listApiKeys(page, PAGE_SIZE);
      setRows(data?.list ?? []);
      setTotal(data?.total ?? 0);
    } catch {
      // request.ts 的统一拦截器已弹提示
    } finally {
      setLoading(false);
    }
  }, [page]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const handleCreate = async () => {
    let values: CreateForm;
    try {
      values = await form.validateFields();
    } catch {
      return; // 表单校验失败，AntD 已标红
    }

    setCreating(true);
    try {
      const vo = await createApiKey(values);
      setCreateOpen(false);
      form.resetFields();

      // 🔴 幂等重放时响应里没有 secret 字段（不是 null），不能当成创建失败
      if (vo?.secret) {
        setSecret(vo.secret);
        showSuccess('创建成功');
      } else {
        showError('该次提交已创建过 Key，明文只在首次创建时返回；需要新 Key 请用「轮换」');
      }
      await reload();
    } catch {
      // 已提示
    } finally {
      setCreating(false);
    }
  };

  const openEdit = (row: ApiKeyVO): void => {
    setEditing(row);
    editForm.setFieldsValue({
      name: row.name,
      qpsLimit: row.qpsLimit,
      dailyLimit: row.dailyLimit
    });
  };

  /**
   * 保存编辑。
   *
   * 🔴 PATCH 是「部分更新」语义：只提交改动过的字段，
   * 未改的字段不传，服务端保持原值 —— 全量回传会把并发改过的值一起覆盖掉。
   */
  const handleEditSave = async (): Promise<void> => {
    if (!editing) return;

    let values: CreateForm;
    try {
      values = await editForm.validateFields();
    } catch {
      return; // 表单校验失败，AntD 已标红
    }

    const payload: CreateForm = {};
    if ((values.name ?? '') !== (editing.name ?? '')) payload.name = values.name;
    if (values.qpsLimit !== editing.qpsLimit) payload.qpsLimit = values.qpsLimit;
    if (values.dailyLimit !== editing.dailyLimit) payload.dailyLimit = values.dailyLimit;

    if (Object.keys(payload).length === 0) {
      setEditing(null);
      showSuccess('未修改任何字段');
      return;
    }

    setSaving(true);
    try {
      await updateApiKey(editing.id, payload);
      setEditing(null);
      showSuccess('保存成功');
      await reload();
    } catch {
      // 统一拦截器已提示
    } finally {
      setSaving(false);
    }
  };

  const handleRotate = (id: string) => {
    // 状态反馈规范 §5：确认弹窗文案统一，确认按钮用 primary + danger
    modal.confirm({
      title: '确认轮换？',
      content: '旧 Key 会立即失效，正在使用它的调用方会立刻中断，确定要继续吗？',
      okText: '确认轮换',
      cancelText: '取消',
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          const r = await rotateApiKey(id, 'web rotate');
          if (r?.secret) {
            setSecret(r.secret);
            showSuccess('轮换成功');
          } else {
            showError('轮换成功，但响应未返回明文，请重试');
          }
          await reload();
        } catch {
          // 已提示，弹窗不关闭由 Modal 自行处理
          throw new Error('rotate failed');
        }
      }
    });
  };

  const handleRevoke = (id: string) => {
    // 状态反馈规范 §5.2：删除类确认文案固定
    modal.confirm({
      title: '确认删除？',
      content: '删除后不可恢复，确定要继续吗？',
      okText: '确认删除',
      cancelText: '取消',
      okButtonProps: { danger: true },
      onOk: async () => {
        try {
          await revokeApiKey(id);
          showSuccess('删除成功');
          await reload();
        } catch {
          showError('删除失败，请重试');
          throw new Error('revoke failed'); // 抛出后弹窗保持打开
        }
      }
    });
  };

  const isRevoked = (r: ApiKeyVO) => r.status === 'revoked';

  const columns: ColumnsType<ApiKeyVO> = [
    {
      title: '名称',
      dataIndex: 'name',
      render: (v: string | undefined) => v || '-'
    },
    {
      title: 'Key',
      dataIndex: 'maskedKey',
      render: (_: string | undefined, r) => (
        <Typography.Text code>{r.maskedKey || r.keyPrefix || '-'}</Typography.Text>
      )
    },
    {
      title: 'QPS',
      dataIndex: 'qpsLimit',
      width: 90,
      render: (v: number | undefined) => v ?? '-'
    },
    {
      title: '每日上限',
      dataIndex: 'dailyLimit',
      width: 110,
      render: (v: number | undefined) => v ?? '-'
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 100,
      // 组件库清单 §6：状态标签必须用语义色（success / error / warning / processing）
      render: (v: string | undefined) =>
        v === 'revoked' ? <Tag color="error">已撤销</Tag> : <Tag color="success">启用</Tag>
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 180,
      render: (v: string | undefined) => v || '-'
    },
    {
      title: '操作',
      key: 'action',
      width: 200,
      align: 'right',
      // 组件库清单 §4：操作列固定在最右侧，文字按钮不用图标
      fixed: 'right',
      render: (_: unknown, r) => (
        <Space size="small">
          <Button type="link" size="small" disabled={isRevoked(r)} onClick={() => openEdit(r)}>
            编辑
          </Button>
          <Button type="link" size="small" disabled={isRevoked(r)} onClick={() => handleRotate(r.id)}>
            轮换
          </Button>
          <Button
            type="link"
            size="small"
            danger
            disabled={isRevoked(r)}
            onClick={() => handleRevoke(r.id)}
          >
            撤销
          </Button>
        </Space>
      )
    }
  ];

  return (
    <div>
      {modalContextHolder}

      <div style={{ marginBottom: token.marginSM }}>
        <Space align="center">
          <ApiOutlined style={{ fontSize: token.fontSizeHeading4, color: token.colorPrimary }} />
          <Typography.Title level={4} style={{ margin: 0 }}>
            API Key
          </Typography.Title>
        </Space>
      </div>

      <Space style={{ marginBottom: token.marginMD }}>
        {/* 一页最多 1 个主按钮 */}
        <Button type="primary" onClick={() => setCreateOpen(true)}>
          新建 Key
        </Button>
        <Button onClick={() => void reload()}>刷新</Button>
      </Space>

      <Table<ApiKeyVO>
        rowKey="id"
        loading={loading}
        columns={columns}
        dataSource={rows}
        scroll={{ x: 'max-content' }}
        // 状态反馈规范 §2：空态文案统一（组件库清单要求用 <EmptyState/>，
        // 该组件尚未交付，这里先用规范文案降级，见 docs 待办）
        locale={{ emptyText: '暂无数据，还没有任何记录' }}
        pagination={{
          current: page,
          pageSize: PAGE_SIZE,
          total,
          showSizeChanger: false,
          onChange: (p) => setPage(p)
        }}
      />

      <Modal
        title="新建 Key"
        open={createOpen}
        onOk={() => void handleCreate()}
        confirmLoading={creating}
        onCancel={() => {
          setCreateOpen(false);
          form.resetFields();
        }}
        okText="创建"
        cancelText="取消"
        destroyOnClose
      >
        <Form form={form} layout="vertical" initialValues={{ qpsLimit: 10, dailyLimit: 1000 }}>
          <Form.Item name="name" label="名称">
            <Input placeholder="请输入名称，例如：生产环境" maxLength={64} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="qpsLimit" label="每秒请求上限">
            <InputNumber min={1} max={1000} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="dailyLimit" label="每日调用上限">
            <InputNumber min={1} max={1000000} style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title="编辑 Key"
        open={editing !== null}
        onOk={() => void handleEditSave()}
        confirmLoading={saving}
        onCancel={() => setEditing(null)}
        okText="保存"
        cancelText="取消"
        destroyOnClose
      >
        <Alert
          type="info"
          showIcon
          message="改名与调整配额不会更换 Key 明文"
          description="改配额后下一次请求即按新上限判定；如需更换明文请使用「轮换」。"
          style={{ marginBottom: token.marginMD }}
        />
        <Form form={editForm} layout="vertical">
          <Form.Item name="name" label="名称">
            <Input placeholder="请输入名称，例如：生产环境" maxLength={64} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item
            name="qpsLimit"
            label="每秒请求上限"
            rules={[{ required: true, message: '请输入每秒请求上限' }]}
          >
            <InputNumber min={1} max={1000} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item
            name="dailyLimit"
            label="每日调用上限"
            rules={[{ required: true, message: '请输入每日调用上限' }]}
          >
            <InputNumber min={1} max={1000000} style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title="保存 Key"
        open={secret !== null}
        onOk={() => setSecret(null)}
        onCancel={() => setSecret(null)}
        okText="我已保存"
        cancelButtonProps={{ style: { display: 'none' } }}
        maskClosable={false}
        closable={false}
      >
        <Alert
          type="warning"
          showIcon
          message="明文只显示这一次"
          description="数据库只保存 SHA-256 哈希，关闭本窗口后永远无法再次查看。"
          style={{ marginBottom: token.marginMD }}
        />
        <Typography.Paragraph
          copyable={{ text: secret ?? '' }}
          code
          style={{ wordBreak: 'break-all', marginBottom: 0 }}
        >
          {secret}
        </Typography.Paragraph>
      </Modal>
    </div>
  );
}
