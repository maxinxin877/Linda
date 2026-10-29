// minicoze-web/src/pages/ChatPage.tsx
import { useState } from 'react';
import { Alert, Button, Card, Empty, Input, List, Space, Tag } from 'antd';
import { CHAT_STREAM_URL } from '../api/chat';
import { postSSE } from '../utils/sse';

/** 对话页占位：仅验证 前端 → Spring → Python 的 SSE 链路（message → done） */
export default function ChatPage() {
  const [text, setText] = useState('你好');
  const [frames, setFrames] = useState<string[]>([]);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const send = (): void => {
    setFrames([]);
    setError(null);
    setRunning(true);
    void postSSE(
      CHAT_STREAM_URL,
      { message: text },
      {
        onMessage: (data) => setFrames((prev) => [...prev, `message ${JSON.stringify(data)}`]),
        onDone: (payload) => {
          setFrames((prev) => [...prev, `done ${JSON.stringify(payload.data)}`]);
          setRunning(false);
        },
        onError: (err) => {
          setError(err.message);
          setRunning(false);
        }
      }
    );
  };

  return (
    <Card title="对话（占位）">
      <Space.Compact style={{ width: '100%' }}>
        <Input value={text} onChange={(e) => setText(e.target.value)} placeholder="输入占位文本" />
        <Button type="primary" loading={running} onClick={send}>
          发送
        </Button>
      </Space.Compact>
      <div style={{ marginTop: 16 }}>
        {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
        {frames.length === 0 ? (
          <Empty description="暂无事件帧（点击发送验证 SSE）" />
        ) : (
          <List
            size="small"
            bordered
            dataSource={frames}
            renderItem={(item) => (
              <List.Item>
                <Tag color={item.startsWith('done') ? 'green' : 'blue'}>{item.split(' ')[0]}</Tag>
                {item}
              </List.Item>
            )}
          />
        )}
      </div>
    </Card>
  );
}
