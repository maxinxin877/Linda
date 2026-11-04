// minicoze-web/src/components/plugin/ToolTestModal.tsx
import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Modal, Typography, theme } from 'antd';
import { testTool } from '../../api/plugin';
import type { PluginToolVO, ToolArgs, ToolResult } from '../../types/plugin';
import { buildExample, parseSchema, toArgs } from '../../utils/jsonSchemaForm';
import SchemaFieldList from './SchemaFieldList';
import ToolResultView from './ToolResultView';

const { Text, Paragraph } = Typography;
const { TextArea } = Input;

interface ToolTestModalProps {
  open: boolean;
  pluginId: string;
  tool: PluginToolVO;
  onClose: () => void;
}

/**
 * 工具测试弹窗，对应后端唯一的执行入口 POST /plugins/{id}/tools/{toolId}/test。
 * 后端那一条 /tools/{pluginId}/{toolCode}/invoke 是给核心 E/C 用的（必传 agentId），插件页不接。
 */
function ToolTestModal({ open, pluginId, tool, onClose }: ToolTestModalProps) {
  const { token } = theme.useToken();
  const [form] = Form.useForm();

  const { fields, wholeFallback } = parseSchema(tool.parameters);
  const [rawText, setRawText] = useState('{\n\n}');
  const [submitting, setSubmitting] = useState(false);
  const [result, setResult] = useState<ToolResult | null>(null);
  const [requestError, setRequestError] = useState<unknown>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [sentArgs, setSentArgs] = useState<ToolArgs | null>(null);

  // 弹窗复用同一个组件实例，不主动清的话会看到上一个工具的结果
  useEffect(() => {
    if (!open) return;
    setResult(null);
    setRequestError(null);
    setFailure(null);
    setSentArgs(null);
  }, [open, tool.id]);

  const fillExample = () => {
    form.setFieldsValue(buildExample(fields));
  };

  const run = async () => {
    setFailure(null);
    setRequestError(null);
    let args: ToolArgs;

    if (wholeFallback) {
      try {
        args = JSON.parse(rawText);
      } catch {
        setFailure('入参不是合法 JSON');
        return;
      }
      if (!args || typeof args !== 'object' || Array.isArray(args)) {
        setFailure('入参必须是一个 JSON 对象');
        return;
      }
    } else {
      let values: Record<string, unknown>;
      try {
        values = await form.validateFields();
      } catch {
        // AntD 已经把红字画在字段下面，这里不再叠加提示
        return;
      }
      const built = toArgs(fields, values);
      if (!built.ok) {
        setFailure(built.errors.join('；'));
        return;
      }
      args = built.args;
    }

    setSentArgs(args);
    setSubmitting(true);
    try {
      setResult(await testTool(pluginId, tool.id, args));
    } catch (error: unknown) {
      // toast 由 request 拦截器弹，这里把原始 error 交给结果视图分类显示
      setRequestError(error);
      // 上一次的成功结果不能留在屏幕上，否则看起来像「重试后还是成功」
      setResult(null);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Modal
      title={`测试工具：${tool.name}`}
      open={open}
      onCancel={onClose}
      width={680}
      destroyOnClose
      footer={[
        <Button
          key="sample"
          onClick={fillExample}
          disabled={Boolean(wholeFallback) || fields.length === 0}
        >
          填充示例
        </Button>,
        <Button key="close" onClick={onClose}>
          关闭
        </Button>,
        <Button key="run" type="primary" loading={submitting} onClick={run}>
          发送测试
        </Button>
      ]}
    >
      <Paragraph type="secondary">{tool.description}</Paragraph>

      <Alert
        style={{ marginBottom: token.marginMD }}
        type="warning"
        showIcon
        message="模拟执行：POST /plugins/{id}/tools/{toolId}/test"
        description={
          <Text>
            后端这段不发任何下游请求、也不查执行器：success 恒为 true、耗时恒为 85ms，
            入参含 city 才回 {'{city,temp,condition}'}，否则回「模拟执行成功」。
            但它并非无条件成功 —— 造数据之前会先跑 validateArgs，缺必填照样报 40000。
          </Text>
        }
      />

      {wholeFallback ? (
        <Form layout="vertical">
          <Form.Item label="入参 JSON" extra={wholeFallback}>
            <TextArea rows={6} value={rawText} onChange={(event) => setRawText(event.target.value)} />
          </Form.Item>
        </Form>
      ) : fields.length === 0 ? (
        <Alert style={{ marginBottom: token.marginMD }} type="info" showIcon message="该工具无需入参，可直接发送" />
      ) : (
        <Form form={form} layout="vertical">
          <SchemaFieldList fields={fields} />
        </Form>
      )}

      {failure && (
        <Alert
          style={{ marginTop: token.marginMD }}
          type="error"
          showIcon
          message="没有发送请求"
          description={failure}
        />
      )}

      <ToolResultView result={result} requestError={requestError} sentArgs={sentArgs} />
    </Modal>
  );
}

export default ToolTestModal;
