// minicoze-web/src/components/plugin/ToolResultView.tsx
import { useState } from 'react';
import { Alert, Button, Collapse, Space, Tag, Typography, theme } from 'antd';
import type { ToolArgs, ToolResult } from '../../types/plugin';
import { errorTextOf, errorTypeOf } from '../../utils/errorType';
import { safeStringify, truncateText } from '../../utils/truncateText';
import { message } from '../../utils/message';
import JsonViewer from './JsonViewer';

const { Text } = Typography;

/** 需求里「结果截断」的阈值。取 4000 是因为一屏 <pre> 大约能放这么多字符，再多就没人看 */
const RESULT_MAX_CHARS = 4000;

interface ToolResultViewProps {
  /** 请求通了、后端给了结果。`success === false` 属于这一档：那是执行层失败，不是请求失败 */
  result: ToolResult | null;
  /** 请求本身失败：HTTP 非 2xx（404/401/500）或业务码非 0 被 unwrap 抛错。传原始 error，这里再分类 */
  requestError?: unknown;
  /** 本次真正发出去的入参，折叠起来供对照 */
  sentArgs?: ToolArgs | null;
}

function DataBlock({ data }: { data: unknown }) {
  const { token } = theme.useToken();
  const [expanded, setExpanded] = useState(false);

  const text = safeStringify(data, 2);
  const shown = expanded ? { text, truncated: false, omitted: 0 } : truncateText(text, RESULT_MAX_CHARS);
  // 执行成功给的是对象，走 JSON 视图；工具报错时 data 常常就是一段中文文本，那种仍按纯文本截断
  const isStructured = data !== null && typeof data === 'object';

  const copy = () => {
    navigator.clipboard.writeText(text).then(
      () => message.success('结果已复制'),
      () => message.error('复制失败，请手动选中')
    );
  };

  return (
    <div>
      {isStructured ? (
        <JsonViewer value={data} maxHeight={240} />
      ) : (
        <pre
          style={{
            margin: 0,
            padding: token.paddingSM,
            maxHeight: expanded ? 480 : 240,
            overflow: 'auto',
            background: token.colorFillQuaternary,
            borderRadius: token.borderRadius,
            fontSize: token.fontSizeSM
          }}
        >
          {shown.text}
        </pre>
      )}
      <Space size={token.marginXS} style={{ marginTop: token.marginXXS }}>
        {!isStructured && shown.truncated && (
          <Button type="link" size="small" style={{ padding: 0 }} onClick={() => setExpanded(true)}>
            展开全部（还有 {shown.omitted} 字符未显示）
          </Button>
        )}
        {!isStructured && expanded && text.length > RESULT_MAX_CHARS && (
          <Button type="link" size="small" style={{ padding: 0 }} onClick={() => setExpanded(false)}>
            收起
          </Button>
        )}
        <Button type="link" size="small" style={{ padding: 0 }} onClick={copy}>
          复制{!isStructured && shown.truncated ? '完整结果' : ''}
        </Button>
      </Space>
    </div>
  );
}

function ToolResultView({ result, requestError, sentArgs }: ToolResultViewProps) {
  const { token } = theme.useToken();

  // ---- 第三态：请求根本没拿到响应 ----
  if (requestError !== undefined && requestError !== null) {
    const type = errorTypeOf(requestError);
    // 404 和「缺必填参数」是两种失败：前者 HTTP 404（40400），后者 HTTP 200 + code 40000，
    // errorTypeOf 把它们分成 notfound / custom，这里必须分开说，合成一个红框就看不出该找谁
    const hint =
      type === 'notfound'
        ? 'HTTP 404：工具不存在或不属于该插件（后端 requireTool 按 pluginId + toolId 查，查不到就 40400）'
        : type === 'custom'
          ? 'HTTP 200 但业务码非 0，常见是后端 validateArgs 判「缺少必填参数: xxx」（code 40000）'
          : undefined;

    return (
      <div style={{ marginTop: token.marginMD }}>
        <Alert
          type="error"
          showIcon
          message="请求失败"
          description={
            <>
              <div>{errorTextOf(requestError, '请求失败')}</div>
              {hint && (
                <Text type="secondary" style={{ display: 'block', marginTop: token.marginXXS }}>
                  {hint}
                </Text>
              )}
            </>
          }
        />
      </div>
    );
  }

  if (!result) return null;

  const ok = result.success === true;

  return (
    <div style={{ marginTop: token.marginMD }}>
      <Space size={token.marginXS} wrap style={{ marginBottom: token.marginXS }}>
        {ok ? <Tag color="success">success</Tag> : <Tag color="error">failed</Tag>}
        <Text type="secondary">耗时 {result.durationMs} ms</Text>
        <Text type="secondary">{result.toolCallId}</Text>
        <Tag bordered={false}>Python 真实执行</Tag>
      </Space>

      {!ok && result.error && (
        <Alert
          style={{ marginBottom: token.marginSM }}
          type="error"
          showIcon
          message="执行未成功"
          description={result.error}
        />
      )}

      {result.data !== null && result.data !== undefined && <DataBlock data={result.data} />}

      {sentArgs && (
        <Collapse
          ghost
          size="small"
          style={{ marginTop: token.marginSM }}
          items={[
            {
              key: 'sent',
              label: '本次发送的入参',
              children: <JsonViewer value={sentArgs} maxHeight={240} />
            }
          ]}
        />
      )}
    </div>
  );
}

export default ToolResultView;
