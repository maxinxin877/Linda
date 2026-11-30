# MiniCoze SDK 变更记录

三种语言 SDK（Java / Python / Node.js）**版本号保持一致**，对外能力与错误语义对齐同一套约定。

当前统一版本：**0.2.0**

---

## 0.2.0

对应服务端分支 `feature/v0.2/merge-preview`。

### 新增

- **不带 agentId 的调用地址**：`POST /v1/agents/run`、`POST /v1/agents/stream`。
  智能体由 **API Key 的绑定关系**决定，调用方不必知道智能体 ID，换智能体只需换一把 Key。
  - Java：新增 `run(RunRequest)`、`run(RunRequest, String traceId)`、`stream(RunRequest, StreamHandler)`、`stream(RunRequest, StreamHandler, String traceId)`
  - Python：`client.run(messages)`、`client.stream(messages, handler)` 的 `agent_id` 参数改为可选
  - Node.js：`client.run(messages)`、`client.stream(messages, handler, agentId?)`
- **Python SDK**（`minicoze-sdk-python`）首次发布：同步 + 流式、指数退避重试、SSE 解析
- **Node.js SDK**（`minicoze-sdk-node`）首次发布：零运行时依赖（Node 18+ 原生 `fetch`），带完整 TypeScript 类型

### 保持兼容

- 带 agentId 的旧地址 `POST /v1/agents/{agentId}/run`、`/stream` 仍可用，
  Java SDK 的 `run(String agentId, RunRequest)`、`stream(String agentId, RunRequest, StreamHandler)` 保留。
- 新接入建议用不带 ID 的写法。

### 重试策略（三语言一致）

| 情况 | 是否重试 |
|---|---|
| `429` / `5xx` / 网络异常 | 重试，指数退避（0.5s、1s、2s… 封顶 8s） |
| `401` / `400` / 业务码非 0 | **不重试**，直接抛错 |

流式调用额外约定：**已经吐出过帧就不再重试**，否则用户会看到重复内容。

### 错误语义

所有失败都携带业务码 / HTTP 状态 / `traceId`，排障时提交 `traceId`。

### 打包与示例工程

- **Python SDK 补 `pyproject.toml`**：此前只有 `requirements.txt`，`pip install -e` 会报
  "does not appear to be a Python project"，只能 `cd` 进目录靠当前目录隐式 import，
  换个目录就 import 失败。现在可正常可编辑安装。
- **新增 `sdk/demo/` 三语言示例工程**：`java-demo`（`mvn compile exec:java`）、
  `python-demo`（`python main.py`）、`node-demo`（`node main.mjs`）。
  三者输出格式一致，都演示同步 + 流式 + 引用 + usage + `401` 错误分支。

### 文档修正：`run()` 返回的是信封

三种语言的 `run()` 返回**完整信封** `{code, message, data, traceId}`，
回答在 `data` 里。此前文档页与 SDK 页的示例写成了 `res.content` / `data["content"]`，
照抄会 `KeyError`（Python）/ 拿到 `undefined`（Node）。已改为：

| 语言 | 正确写法 |
|---|---|
| Python | `resp["data"]["content"]` |
| Node.js | `resp.data.content` |
| Java | `resp.content()` —— **例外**，SDK 构建 `RunResponse` 时已把 `data` 拆出来 |

流式调用不受影响，回调参数直接是该帧载荷。

---

## 0.1.0

首个版本（仅 Java SDK）。

- `POST /v1/agents/{agentId}/run` 同步调用，服务端把整条流聚合成 JSON
- `POST /v1/agents/{agentId}/stream` 流式调用，SSE 逐帧回调
- 内置指数退避重试与错误可重试性判定
- 静默断连检测：未收到 `done` 帧视为失败，不误判为成功
