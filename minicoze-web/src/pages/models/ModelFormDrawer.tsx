// minicoze-web/src/pages/models/ModelFormDrawer.tsx
import { useEffect, useMemo, useState } from 'react';
import { Alert, AutoComplete, Button, Drawer, Form, Input, InputNumber, Radio, Select, Space, Tooltip, Typography } from 'antd';
import ProviderLogo from '@/components/ProviderLogo';
import { modelApi } from '@/api/model';
import { showSuccess } from '@/utils/message';
import { MODEL_TYPE_LABEL, MODEL_TYPE_ORDER, allowedModelTypes, needsEmbeddingDim } from '@/types/model';
import type { ModelConfig, ModelProvider, ModelType } from '@/types/model';

interface Props {
  open: boolean;
  mode: 'create' | 'edit';
  record: ModelConfig | null;
  providers: ModelProvider[];
  onClose: () => void;
  onSaved: () => void;
}

interface FormValues {
  providerCode: string;
  name: string;
  modelName: string;
  modelType: ModelType;
  embeddingDim?: number;
  /** 该模型支持的向量维度档位（数组，提交时转 CSV） */
  embeddingDims?: number[];
  baseUrl?: string;
  apiKey?: string;
  remark?: string;
}

/**
 * 可选向量维度档位。
 *
 * <p>只列「已建 HNSW 索引」的维度 —— 后端 pgvector 的索引建在
 * {@code ((embedding::vector(N)) vector_cosine_ops)} 表达式上，N 必须与检索 SQL 一致，
 * 否则索引不命中、检索退化为全表顺序扫描。
 *
 * <p>后端有同一份白名单（EmbeddingDims.INDEXED_DIMS）并会在保存时校验，
 * 两边必须保持一致。
 */
const DIM_PRESETS = [256, 512, 1024, 1536];

/** CSV → 数字数组（去重、升序、忽略脏数据） */
function parseDims(csv?: string | null): number[] | undefined {
  if (!csv) return undefined;
  const dims = csv
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
    .map(Number)
    .filter((n) => Number.isFinite(n) && n > 0);
  if (dims.length === 0) return undefined;
  return Array.from(new Set(dims)).sort((a, b) => a - b);
}

/** 数字数组 → CSV */
function formatDims(dims?: number[]): string {
  if (!dims || dims.length === 0) return '';
  return Array.from(new Set(dims))
    .sort((a, b) => a - b)
    .join(',');
}

const API_KEY_RULE = {
  pattern: /^[A-Za-z0-9._-]{8,512}$/,
  message: 'Key 长度须为 8~512，且只能包含字母、数字、点、下划线、连字符'
};

/**
 * 新建 / 编辑模型（Drawer 560，复杂表单走侧边抽屉）。
 *
 * <p>编辑时：服务商、类型、维度不可改（后端只做变更检测，改则 40000）；
 * API Key 留空表示不修改（后端语义：不传即保持原值）。
 */
export default function ModelFormDrawer({ open, mode, record, providers, onClose, onSaved }: Props) {
  const [form] = Form.useForm<FormValues>();
  const [saving, setSaving] = useState(false);
  const isEdit = mode === 'edit';

  const modelType = Form.useWatch('modelType', form) ?? 'chat';
  const providerCode = Form.useWatch('providerCode', form);
  const selectedProvider = providers.find((item) => item.code === providerCode);

  /**
   * 该服务商能建的类型。编辑态额外保留"当前值"，
   * 否则历史数据（比如之前存成 chat 的 model）会显示成一个不可选中的值。
   */
  const selectableTypes = useMemo(() => {
    const list = allowedModelTypes(providerCode);
    if (isEdit && record && !list.includes(record.modelType)) {
      return [...list, record.modelType];
    }
    return list;
  }, [providerCode, isEdit, record]);

  // 先选了「视频生成」再改服务商 → 自动回落到对话，避免提交时被绕过校验
  useEffect(() => {
    if (!open || isEdit) {
      return;
    }
    if (!selectableTypes.includes(modelType)) {
      form.setFieldValue('modelType', 'chat');
    }
  }, [open, isEdit, selectableTypes, modelType, form]);

  useEffect(() => {
    if (!open) {
      return;
    }
    form.resetFields();
    if (isEdit && record) {
      form.setFieldsValue({
        providerCode: record.providerCode,
        name: record.name,
        modelName: record.modelName,
        modelType: record.modelType,
        embeddingDim: record.embeddingDim ?? undefined,
        embeddingDims: parseDims(record.embeddingDims),
        baseUrl: record.baseUrl ?? undefined,
        remark: record.remark ?? undefined,
        apiKey: undefined
      });
    } else {
      form.setFieldsValue({ modelType: 'chat', providerCode: undefined });
    }
  }, [open, isEdit, record, form]);

  const submit = async () => {
    const values = await form.validateFields();
    setSaving(true);
    try {
      if (isEdit && record) {
        await modelApi.updateModel(record.id, {
          providerCode: values.providerCode,
          name: values.name.trim(),
          modelName: values.modelName.trim(),
          modelType: values.modelType,
          embeddingDim: needsEmbeddingDim(values.modelType) ? values.embeddingDim : undefined,
          // 支持档位：CSV 提交。传空串 = 清除，只保留默认维度一档
          embeddingDims:
            needsEmbeddingDim(values.modelType) ? formatDims(values.embeddingDims) : undefined,
          // 空串 = 清除模型级覆盖，回到"继承服务商默认地址"
          baseUrl: values.baseUrl?.trim() ?? '',
          apiKey: values.apiKey?.trim() ? values.apiKey.trim() : undefined,
          remark: values.remark?.trim() ?? ''
        });
        showSuccess('保存成功');
      } else {
        await modelApi.createModel({
          providerCode: values.providerCode,
          name: values.name.trim(),
          modelName: values.modelName.trim(),
          modelType: values.modelType,
          embeddingDim: needsEmbeddingDim(values.modelType) ? values.embeddingDim : undefined,
          embeddingDims:
            needsEmbeddingDim(values.modelType) ? formatDims(values.embeddingDims) : undefined,
          baseUrl: values.baseUrl?.trim() || undefined,
          apiKey: (values.apiKey ?? '').trim(),
          remark: values.remark?.trim() || undefined
        });
        showSuccess('创建成功');
      }
      onSaved();
    } catch {
      // 错误提示由 request 拦截器统一处理
    } finally {
      setSaving(false);
    }
  };

  return (
    <Drawer
      open={open}
      width={560}
      title={isEdit ? '编辑模型' : '新建模型'}
      onClose={onClose}
      destroyOnClose
      footer={
        <Space style={{ float: 'right' }}>
          <Button onClick={onClose}>取消</Button>
          <Button type="primary" loading={saving} onClick={() => void submit()}>
            保存
          </Button>
        </Space>
      }
    >
      <Form form={form} layout="vertical" requiredMark="optional">
        <Form.Item
          name="providerCode"
          label="服务商"
          rules={[{ required: true, message: '请选择服务商' }]}
        >
          <Select
            disabled={isEdit}
            placeholder="请选择服务商"
            showSearch
            optionFilterProp="label"
            options={providers.map((item) => ({
              value: item.code,
              label: item.status === 'active' ? item.name : `${item.name}（已停用）`
            }))}
            // 选中项与下拉项都带品牌徽标；label 保持字符串，搜索才能按名称过滤
            // 图标优先用服务商自己上传的（icon 为 fileId），没有才回落内置品牌图
            labelRender={(option) => (
              <Space size={8}>
                <ProviderLogo
                  code={String(option.value ?? '')}
                  icon={providers.find((item) => item.code === option.value)?.icon}
                  size={18}
                />
                <span>{option.label}</span>
              </Space>
            )}
            optionRender={(option) => (
              <Space size={8}>
                <ProviderLogo
                  code={String(option.value ?? '')}
                  icon={providers.find((item) => item.code === option.value)?.icon}
                  size={20}
                />
                <span>{option.label}</span>
              </Space>
            )}
          />
        </Form.Item>

        <Form.Item
          name="name"
          label="模型名称"
          rules={[{ required: true, message: '请输入模型名称' }, { max: 100, message: '最长 100 字符' }]}
        >
          <Input placeholder="请输入模型名称（同一账号下不可重复）" />
        </Form.Item>

        <Form.Item
          name="modelName"
          label="模型标识"
          extra="上游请求体里的 model 字段，如 deepseek-chat、text-embedding-v4"
          rules={[{ required: true, message: '请输入模型标识' }, { max: 100, message: '最长 100 字符' }]}
        >
          <AutoComplete
            placeholder="请输入模型标识"
            options={(selectedProvider?.suggestedModels ?? []).map((value) => ({ value }))}
            filterOption={(input, option) => String(option?.value ?? '').includes(input)}
          />
        </Form.Item>

        <Form.Item
          name="modelType"
          label="模型类型"
          extra={
            isEdit
              ? '类型与维度创建后不可修改，如需变更请删除后重建'
              : `该服务商可建：${selectableTypes.map((type) => MODEL_TYPE_LABEL[type]).join(' / ')}`
          }
          rules={[{ required: true, message: '请选择模型类型' }]}
        >
          <Radio.Group disabled={isEdit} style={{ display: 'flex', flexWrap: 'wrap', gap: 8 }}>
            {MODEL_TYPE_ORDER.map((type) => {
              const supported = selectableTypes.includes(type);
              return (
                <span key={type}>
                  <Tooltip
                    title={
                      supported
                        ? undefined
                        : `${selectedProvider?.name ?? providerCode ?? '该服务商'}没有接入${MODEL_TYPE_LABEL[type]}模型`
                    }
                  >
                    {/* Tooltip 需要可 hover 的元素，禁用的 Radio 本身收不到事件，故包一层 span */}
                    <Radio value={type} disabled={!supported}>
                      {MODEL_TYPE_LABEL[type]}
                    </Radio>
                  </Tooltip>
                </span>
              );
            })}
          </Radio.Group>
        </Form.Item>

        {modelType === 'vision' ? (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 16 }}
            message="视觉理解模型沿对话协议（/chat/completions）接入，可直接一键探活；Agent / 工作流目前仍只认「对话」类型。"
          />
        ) : null}

        {modelType === 'video' ? (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 16 }}
            message="视频生成走异步任务接口（如火山方舟 /contents/generations/tasks），暂不支持一键探活；这里只做模型登记。"
          />
        ) : null}

        {modelType === 'rerank' ? (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 16 }}
            message="重排模型按 OpenAI 兼容约定调用 {baseUrl}/rerank，baseUrl 填到 /v1 这一层；各厂商请求字段略有差异，暂不支持一键探活。"
          />
        ) : null}

        {needsEmbeddingDim(modelType) ? (
          <Form.Item
            name="embeddingDim"
            label="向量维度"
            extra="必须与知识库索引维度一致（如 text-embedding-v4 为 1024）"
            rules={[{ required: true, message: '请输入向量维度' }]}
          >
            <InputNumber
              disabled={isEdit}
              min={1}
              max={8192}
              style={{ width: '100%' }}
              placeholder="请输入向量维度"
            />
          </Form.Item>
        ) : null}

        {needsEmbeddingDim(modelType) ? (
          <Form.Item
            name="embeddingDims"
            label="支持的维度档位"
            extra="该模型支持哪些向量维度；建库时只能从中选。留空表示仅支持上面填写的默认维度"
            tooltip="不同服务商的模型支持维度不同，填了服务商不支持的档位会在建库探活时报错"
          >
            <Select
              aria-label="embedding-dims-select"
              mode="multiple"
              allowClear
              placeholder="选择支持的维度档位（可留空）"
              options={DIM_PRESETS.map((d) => ({ value: d, label: `${d} 维` }))}
            />
          </Form.Item>
        ) : null}

        <Form.Item
          name="baseUrl"
          label="Base URL"
          extra={`只填 API 根地址，不要带 /chat/completions；留空则继承服务商${
            selectedProvider?.baseUrl ? `（${selectedProvider.baseUrl}）` : ''
          }`}
          rules={[
            { max: 255, message: '最长 255 字符' },
            {
              validator: (_, value?: string) =>
                !value || value.trim().startsWith('http')
                  ? Promise.resolve()
                  : Promise.reject(new Error('请填写以 http(s):// 开头的地址'))
            }
          ]}
        >
          <Input placeholder="https://api.deepseek.com/v1" />
        </Form.Item>

        <Form.Item
          name="apiKey"
          label="API Key"
          extra={isEdit ? '留空表示不修改；修改后旧 Key 立即失效' : '加密入库，只显示前 4 位，任何接口都不会返回明文'}
          rules={isEdit ? [API_KEY_RULE] : [{ required: true, message: '请输入 API Key' }, API_KEY_RULE]}
        >
          <Input.Password placeholder={isEdit ? '留空表示不修改' : '请输入 API Key'} autoComplete="new-password" />
        </Form.Item>

        <Form.Item name="remark" label="备注" rules={[{ max: 500, message: '最长 500 字符' }]}>
          <Input.TextArea rows={3} placeholder="选填，例如：生产环境 / 测试用" maxLength={500} showCount />
        </Form.Item>

        {isEdit ? (
          <Typography.Text type="secondary">
            当前 Key：{record?.apiKeyPrefix ?? '-'}；如需更换请直接填写新的 Key。
          </Typography.Text>
        ) : null}
      </Form>
    </Drawer>
  );
}
