// minicoze-web/src/components/pluginEval/EvalDatasetCreateModal.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Modal, Select, Space, Typography, theme } from 'antd';
import { getPluginDetail, listPlugins } from '../../api/plugin';
import type { PluginToolVO, PluginVO } from '../../types/plugin';
import { createPluginDataset } from '../../api/pluginEval';
import type { CreatePluginDatasetRequest, EvalDataset } from '../../types/pluginEval';
import { errorTextOf } from '../../utils/errorType';

const { Text } = Typography;

interface EvalDatasetCreateModalProps {
  open: boolean;
  onClose: () => void;
  onCreated: (dataset: EvalDataset) => void;
  /** 从某个插件页带进来的预选插件 id，打开时直接选中并把工具列出来 */
  presetPluginId?: string | null;
}

interface PluginOption {
  value: string;
  label: string;
}

/**
 * 新建插件评测集：一个数据集绑死「某个插件的某个工具」。
 *
 * 工具只能从下拉里选，不给手填：后端 createPluginDataset 只校验 toolCode 非空，
 * 不校验这个插件下真有该工具（EvalServiceImpl:133-139）。名字写错不会在建集时报错，
 * 而要等到跑批那一刻才以「该插件下工具不存在」的形式暴露出来，而且那时已经建了批次、
 * 写了一堆 failed 流水。在手填这一步挡住，比在结果页解释为什么全红便宜得多。
 */
function EvalDatasetCreateModal({ open, onClose, onCreated, presetPluginId }: EvalDatasetCreateModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm<CreatePluginDatasetRequest>();
  const [plugins, setPlugins] = useState<PluginVO[]>([]);
  const [tools, setTools] = useState<PluginToolVO[]>([]);
  const [toolsLoading, setToolsLoading] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  // 插件列表只在弹窗打开时取一次：这一层不缓存，关掉再开就是最新数据
  useEffect(() => {
    if (!open) return;
    let ignore = false;
    listPlugins({ silent: true })
      .then((data) => {
        if (ignore) return;
        setPlugins(data.list ?? []);
      })
      .catch(() => {
        // 插件列表拉不到不弹 toast（silent），但必须让人知道原因，否则下拉是空的看不出为什么
        if (!ignore) setFailure('插件列表加载失败，请确认后端服务已启动');
      });
    return () => {
      ignore = true;
    };
  }, [open]);

  // 预选插件：从插件详情页带 pluginId 进来时，把工具列表一起补上
  useEffect(() => {
    if (!open || !presetPluginId) return;
    form.setFieldsValue({ pluginId: presetPluginId, toolCode: undefined });
    loadTools(presetPluginId);
    // loadTools 是 stable 的模块级函数，form 由 AntD 保证引用不变
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, presetPluginId]);

  const loadTools = (pluginId: string) => {
    setTools([]);
    setToolsLoading(true);
    getPluginDetail(pluginId, { silent: true })
      .then((detail) => setTools(detail.tools ?? []))
      .catch(() => setTools([]))
      .finally(() => setToolsLoading(false));
  };

  const submit = async () => {
    const values = await form.validateFields();
    setFailure(null);
    setSubmitting(true);
    try {
      onCreated(await createPluginDataset({ ...values, name: values.name.trim(), toolCode: values.toolCode.trim() }));
    } catch (error: unknown) {
      // 40300（不是自己的插件）/ 40400（插件不存在或已删）都在这里落到内联提示
      setFailure(errorTextOf(error, '创建评测集失败'));
    } finally {
      setSubmitting(false);
    }
  };

  const pluginOptions: PluginOption[] = plugins.map((plugin) => ({
    value: plugin.id,
    label: `${plugin.name}（${plugin.code}）`
  }));

  return (
    <Modal
      title="新建插件评测集"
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
          label="插件"
          name="pluginId"
          rules={[{ required: true, message: '请选择插件' }]}
          extra="只有你自己有权限访问的插件能建评测集，后端会先校验一次插件归属"
        >
          <Select
            showSearch
            optionFilterProp="label"
            placeholder="选择被评测的插件"
            options={pluginOptions}
            notFoundContent={plugins.length ? '没有匹配的插件' : '暂无插件'}
            onChange={(pluginId: string) => {
              // 换插件必须清掉上一个插件的工具名，否则会把 A 插件的工具挂到 B 插件上，
              // 后端按 pluginId + code 反查工具，查不到只在跑批时才炸
              form.setFieldsValue({ toolCode: undefined });
              loadTools(pluginId);
            }}
          />
        </Form.Item>

        <Form.Item
          label="工具"
          name="toolCode"
          rules={[{ required: true, message: '请选择工具' }]}
          extra="评测的粒度是「一个工具的调用」。存的是工具编码，后端按它反查工具并转发给 Python 执行器"
        >
          <Select
            placeholder={tools.length ? '选择要评测的工具' : '请先选择插件'}
            loading={toolsLoading}
            disabled={!toolsLoading && tools.length === 0}
            options={tools.map((tool) => ({
              value: tool.code,
              label: `${tool.name}（${tool.code}）`
            }))}
            notFoundContent={toolsLoading ? '加载中…' : '该插件下没有可用工具'}
          />
        </Form.Item>

        <Form.Item
          label="评测集名称"
          name="name"
          rules={[
            { required: true, whitespace: true, message: '请输入评测集名称' },
            { max: 100, message: '名称不能超过 100 字符' }
          ]}
        >
          <Input placeholder="例如：天气工具回归集" />
        </Form.Item>

        <Form.Item
          label="说明"
          name="description"
          rules={[{ max: 500, message: '说明不能超过 500 字符' }]}
        >
          <Input.TextArea rows={3} placeholder="这批用例覆盖什么场景（可留空）" />
        </Form.Item>
      </Form>

      <Space direction="vertical" size={2}>
        <Text type="secondary" style={{ fontSize: 12 }}>
          后端没有改名的接口：名称写错只能删了重建。
        </Text>
      </Space>

      {failure && <Alert style={{ marginTop: token.marginSM }} type="error" showIcon message="创建失败" description={failure} />}
    </Modal>
  );
}

export default EvalDatasetCreateModal;
