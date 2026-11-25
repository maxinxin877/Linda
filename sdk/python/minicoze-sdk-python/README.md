# minicoze-sdk-python

MiniCoze 开放平台 Python SDK：同步调用 + 流式调用，内置指数退避重试与 SSE 解析。

## 安装

```bash
pip install -r requirements.txt
```

## 快速上手

```python
import os
from minicoze import MinicozeClient, StreamHandler

client = MinicozeClient(
    base_url="http://localhost:8080/api",
    api_key=os.environ["MINICOZE_API_KEY"],
)

# 同步：等服务端聚合后一次返回
resp = client.run([{"role": "user", "content": "你们的退货政策是什么"}])
print(resp["data"]["content"])
for ref in resp["data"].get("references", []):
    print(ref["docName"], ref["score"])

# 流式：逐帧回调
class Printer(StreamHandler):
    def on_token(self, data):
        print(data.get("delta", ""), end="")

client.stream([{"role": "user", "content": "你好"}], Printer())
```

## 鉴权

所有调用走 `Authorization: Bearer sk-xxx`，明文只在创建 Key 时返回一次。

## 地址的两种写法

| 写法 | 说明 |
|---|---|
| `client.run(messages)` | 智能体由 Key 绑定关系决定，地址不带 agentId（**推荐**） |
| `client.run(messages, agent_id="123")` | 显式传智能体 ID，走兼容的旧地址 |

## 重试策略

- `429` / `5xx` / 网络异常：指数退避重试（0.5s、1s、2s…封顶 8s），默认 3 次
- `401` / `400` / 业务码非 0：不重试，直接抛 `MinicozeError`
- 可用 `MinicozeClient(..., max_retries=0)` 关闭重试

## 错误处理

所有失败抛 `MinicozeError`，携带 `code` / `http_status` / `trace_id`，排障时提交 `trace_id`。
