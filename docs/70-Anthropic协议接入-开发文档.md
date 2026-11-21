# Anthropic 协议接入 — 开发文档

> 日期：2026-11-17
> 归属：对话模块（`conversation/`）+ 核心 E 编排层（`minicoze-ai`），均由 zhutao 负责
> 状态：**主对话链路已实现并用真实模型验证通过**；上下文压缩与视觉理解待做
> 背景：团队此前只要求 OpenAI 协议，`f366c07` 新增了 `anthropic` 协议，
> 但对话链路从未接入，导致 Anthropic 模型「探活能通、对话必挂」

---

## 零、结论先行

**对话链路三处调用原本全部硬编码 OpenAI 协议，不符合团队新规定。**

| # | 调用点 | 文件 | 原状 | 现状 |
|---|---|---|---|---|
| 1 | 主对话（流式） | `minicoze-ai/app/client/llm.py` | `/chat/completions` + `Bearer` | **已实现** |
| 2 | 上下文压缩 | `conversation/stream/ContextCompressionService.java` | `/chat/completions` + `Bearer` | 待做 |
| 3 | 视觉理解 | `conversation/service/impl/GlmVisionServiceImpl.java` | `/chat/completions` + `Bearer` | 待做 |

`protocol` 字段原本在 `ModelConnectionAdapter` 被丢弃，整条链直到 Python 都拿不到它。
**现已贯通**：`model_provider.protocol` → `ModelCredentialsVO` → `ModelConnection`
→ `AgentRuntimeContext.AgentConfig` → Python `AgentConfig.protocol` → `LlmClient`。

**最隐蔽的问题不是 URL 拼错，而是流式解析**：`llm.py` 原用
`for choice in chunk.get("choices") or []` 遍历，Anthropic 响应没有 `choices`，
**每一帧都会被静默跳过**——不报错、不输出、转圈到超时。这比 404 难查得多。

---

## 零点五、实现结果（2026-11-17 实测）

| 验证项 | 结果 |
|---|---|
| Anthropic 模型端到端对话 | HTTP 200，正文完整正确 |
| OpenAI 模型端到端对话（回归） | HTTP 200，正常 |
| Python 测试 | 178 passed（153 原有 + 25 新增） |
| 后端测试 | 883 run / 0 fail / 0 error / 35 skip |

实际改动文件：

| 模块 | 文件 | 改动 |
|---|---|---|
| Python | `app/client/protocols.py` | **新增**：协议适配核心 |
| Python | `app/client/llm.py` | 接入协议层，改为逐帧委托 |
| Python | `app/agent/schema.py` | `AgentConfig` 加 `protocol` 字段 |
| Python | `app/agent/runtime.py` | 传 `protocol` 给 `LlmClient` |
| Java | `ModelConnectionProvider` | `ModelConnection` 加 `protocol`（第 4 字段） |
| Java | `ModelConnectionAdapter` | 透传 `credentials.protocol()` |
| Java | `AgentRuntimeContext.AgentConfig` | 末尾加 `protocol` |
| Java | `AgentConfigServiceImpl` | `build()` 填入协议；`buildForTrace()` 传 null |
| Java | `DevLlmConfig` | 本地开发通道固定 `"openai"` |

**实测暴露、且文档规格里查不到的两个关键点**见 §1.3.1 与 §1.4.1，
实现前务必先读——它们直接决定了架构选择。

---

## 一、两套协议对照（权威规格）

来源：阿里云百炼 Anthropic 兼容文档、腾讯云 Anthropic Message 协议说明。

### 1.1 请求

| 维度 | OpenAI 兼容 | Anthropic Messages |
|---|---|---|
| 端点 | `{baseUrl}/chat/completions` | `{baseUrl}/messages` |
| 鉴权 | `Authorization: Bearer {key}` | `x-api-key: {key}` |
| 必需头 | `Content-Type` | `Content-Type` + **`anthropic-version: 2023-06-01`** |
| `max_tokens` | 可选 | **必填** |
| 系统提示 | `messages` 里 `role: system` | **顶层 `system` 字段**，不在 messages 内 |
| `temperature` | `[0, 2]` | `[0, 1]` |
| `top_k` | 无 | 有（`stop_sequences` 亦有） |
| 工具定义 | `{type:function, function:{name,description,parameters}}` | `{name, description, input_schema}`（平铺） |
| 工具选择 | `tool_choice: "auto"` 字符串 | `tool_choice: {type:"auto"}` 对象 |
| 图片 | `{type:image_url, image_url:{url:"data:..."}}` | `{type:image, source:{type:base64, media_type, data}}` |

### 1.2 响应（非流式）

| OpenAI | Anthropic |
|---|---|
| `choices[0].message.content` | `content[]` 数组，取 `type=="text"` 的块 |
| `choices[0].message.reasoning_content` | `content[]` 里 `type=="thinking"` 的 `thinking` 字段 |
| `choices[0].finish_reason` | `stop_reason`（`end_turn` / `max_tokens` / `tool_use`） |
| `usage.prompt_tokens` | `usage.input_tokens` |
| `usage.completion_tokens` | `usage.output_tokens` |

### 1.3 流式 SSE（**最容易写错的部分**）

| OpenAI | Anthropic |
|---|---|
| 每条 `data: {...}`，结束是 `data: [DONE]` | 每条 `data: {...}`，**结束是 `{"type":"message_stop"}`，没有 `[DONE]`** |
| `choices[0].delta.content` | `content_block_delta` → `delta.type=="text_delta"` → `delta.text` |
| `choices[0].delta.reasoning_content` | `content_block_delta` → `delta.type=="thinking_delta"` → `delta.thinking` |
| `choices[0].delta.tool_calls[]` | `content_block_start`(tool_use) + `content_block_delta` → `delta.type=="input_json_delta"` → `delta.partial_json` |
| `choices[0].finish_reason` | `message_delta` → `delta.stop_reason` |
| `usage`（最后一帧） | `message_start` 给 `input_tokens`；`message_delta` 给完整 usage |
| 无 | `message_start` / `content_block_start` / `content_block_stop` / `ping`（需忽略） |

Anthropic 流式帧示例（实测格式）：

```
{"type":"message_start","message":{"id":"msg_xxx","model":"...","content":[],"usage":{"input_tokens":15,"output_tokens":0}}}
{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}
{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"..."}}
{"type":"content_block_stop","index":0}
{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}
{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"你好"}}
{"type":"content_block_stop","index":1}
{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"input_tokens":15,"output_tokens":1078}}
{"type":"message_stop"}
```

#### 1.3.1 原始 SSE 是「两行一帧」，且会插 ping（实测关键）

上面是**帧内容**（`data:` 里那段 JSON）。实际网络上是：

```
event: message_start
data: {"type":"message_start","message":{...}}
event: content_block_start
data: {"type":"content_block_start","index":0,"content_block":{...}}
event: ping
data: {"type":"ping"}
event: content_block_delta
data: {"type":"content_block_delta","index":0,"delta":{...}}
```

**三条实现要点**：

1. **每帧是 `event:` + `data:` 两行**（OpenAI 只有 `data:` 单行）。
   解析时只需认 `data:` 行——`data` 里的 `type` 字段已足够判断帧类型，
   **不要依赖 `event:` 行**（它与 `data.type` 重复，且不是所有兼容实现都发）。

2. **`ping` 帧会随机插入**（实测第一帧之后就有）。
   必须显式忽略，否则会被当成未知帧。

3. **没有 `[DONE]`**（实测确认）。结束判据是 `{"type":"message_stop"}`。
   但代码里 `[DONE]` 的兜底仍要保留（两条路径都认），
   因为网关中间层有可能补一个。

对应的实现（`app/client/protocols.py`）：

```python
if frame_type == "ping":
    return (None, None)      # 实测会随机插入的保活帧

def is_stream_end(payload, chunk, protocol):
    if payload == "[DONE]":                              # 两套协议都认
        return True
    if chunk and resolve_protocol(protocol) == "anthropic":
        return chunk.get("type") == "message_stop"
    return False
```

### 1.4 多轮工具历史（**必须转换，且有隐藏约束**）

Anthropic **没有独立 `tool` role**。工具结果要包成 `user` 消息里的 `tool_result` 块：

```json
// OpenAI
{"role":"assistant","tool_calls":[{"id":"call_1","type":"function","function":{"name":"get_weather","arguments":"{\"city\":\"北京\"}"}}]}
{"role":"tool","tool_call_id":"call_1","content":"晴，25℃"}

// Anthropic
{"role":"assistant","content":[{"type":"tool_use","id":"toolu_1","name":"get_weather","input":{"city":"北京"}}]}
{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_1","content":"晴，25℃"}]}
```

**注意**：`tool_use.input` 是对象（非 JSON 字符串），`tool_result.content` 是字符串。

#### 1.4.1 实测发现的隐藏约束（**文档里几乎没有，但一定会踩**）

2026-11-17 实测：只回传 `tool_use` 块 → **HTTP 400**：

```
{"type":"error","error":{"type":"invalid_request_error",
 "message":"The `content[].thinking` in the thinking mode must be passed back to the API."}}
```

**原因**：`deepseek-flash` 这类模型默认开启 thinking，响应里第一块是
`{"type":"thinking","thinking":"...","signature":"..."}`。第二轮请求时，
**上一轮 assistant 的 thinking 块及其 signature 必须原样回传**，否则 400。

实测通过的做法：把第一轮响应的 `content` 数组**整体原样**放进 assistant 消息。

```
第一轮响应 content: [thinking, tool_use]
第二轮请求 messages:
  {"role":"user","content":"北京天气如何"}
  {"role":"assistant","content":[ <第一轮 content 原样> ]}
  {"role":"user","content":[{"type":"tool_result",...}]}
结果：HTTP 200，正文正确
```

**这对实现的深远影响**：

这意味着 **Anthropic 链路下，`thinking` 块不能丢**。而当前架构里：

- `LlmDelta` 只带 `content` / `reasoning` / `tool_calls` 的**文本增量**，
  没有地方存 `signature`
- Java 侧 `message` 表存的是**纯文本** `content`，
  丢弃了块结构和 signature
- 下一轮对话时，历史消息从数据库读出来是纯文本，**无法还原成 thinking 块**

**所以「Anthropic + 工具 + 多轮」这个组合在当前架构下是不成立的。**

三条可选路径（**必须选一条，不能回避**）：

| 方案 | 做法 | 代价 |
|---|---|---|
| **A. 禁用 thinking** | 请求带 `thinking: {"type":"disabled"}` | 最简单，但损失推理能力；实测该字段 DeepSeek 支持 |
| **B. 存的不是文本而是块** | `message.content` 改存 JSON 块数组 + signature | 改动面极大，影响所有模块和前端渲染 |
| **C. 只在同一轮内保留** | 工具往返期间在内存里带着原始 content，落库仍存纯文本 | 只能撑「同一轮多次工具调用」，**跨轮会 400** |

**推荐 A**：先让功能可用。`thinking: {"type":"disabled"}` 是显式关闭，
代价是失去思维链展示，但能保证工具多轮正常工作。

如果要保留思维链，那需要 B，属于架构级改造，**不在本次范围**。

#### 1.4.2 方案 A 已实测验证通过

2026-11-17 同机实测对比：

| 配置 | 第一轮响应块 | 第二轮回传 | 结果 |
|---|---|---|---|
| 默认（thinking 开） | `[thinking, tool_use]` | 原样带 thinking | **200** |
| 默认（thinking 开） | `[thinking, tool_use]` | 只回 tool_use | **400** |
| **`thinking: disabled`** | **`[text, tool_use]`** | **只回 tool_use** | **200** |

**结论**：关闭 thinking 后响应里**不再有 thinking 块**，也就不存在
「必须原样回传 signature」的约束，当前「历史存纯文本」的架构可直接使用。

**因此 Anthropic 协议的实现中，必须默认带 `thinking: {"type":"disabled"}`。**

**实现时必须在代码注释里写明这个约束**，否则后来人看到「为什么关 thinking」
会莫名其妙地把它打开，导致随机 400。

#### 1.4.3 连带影响：思维链展示

关闭 thinking 意味着 Anthropic 模型**不会有思维链输出**，
前端的 reasoning 区域对 Anthropic 模型恒为空。这是有意的取舍，不是 bug。

OpenAI 协议的模型（如 DeepSeek 的 `reasoning_content`）不受影响，
仍正常展示思维链。

---

## 二、根因：protocol 在传递链上被切断

```
model_provider.protocol                       ← 库里有 openai / anthropic
  ↓
ModelCredentialsVO(..., protocol, ...)        ← 有（f366c07 新增第 4 字段）
  ↓
ModelConnectionAdapter.java:69  **断点**
    new ModelConnection(baseUrl, modelName, apiKey)      ← 只有 3 字段
  ↓
AgentRuntimeContext.AgentConfig               ← 12 字段，无 protocol
  ↓
Python AgentConfig(BaseModel)                 ← schema.py，无 protocol
  ↓
llm.py → 写死 OpenAI
```

**为什么没被发现**：`ModelConnectionProvider` 的注释写的是

> 基础 D 侧负责：**非 openai 协议拒绝入库**

但这句**已不符合事实**——`ModelProviderServiceImpl:41` 早已放开为
`ALLOWED_PROTOCOLS = {openai, anthropic}`。注释没跟着改，误导了后来人。

**这个注释必须一并修正**，否则下次还会有人以为「只有 openai」。

---

## 三、验证环境（已就绪）

### 3.1 你配置的模型

| 字段 | 值 |
|---|---|
| `model_config.id` | `2122609144463781890` |
| 名称 | `deepseek-flash-a` |
| `provider_code` | `deepseek-falsh` |
| `model_name` | `deepseek-flash` |
| `model_type` | `chat` |
| `base_url` | `https://api.deepseek.com/anthropic` |
| `status` | active |

### 3.2 实测结果（2026-11-17，已用真实 Key 验证）

**端点路径：两种写法都能通**（DeepSeek 做了路由兼容）

| 路径 | 结果 |
|---|---|
| `POST https://api.deepseek.com/anthropic/v1/messages` | **HTTP 200** |
| `POST https://api.deepseek.com/anthropic/messages` | **HTTP 200** |
| `POST https://api.deepseek.com/v1/chat/completions`（对照） | HTTP 200 |

**建议用 `{baseUrl}/v1/messages`**，因为 `baseUrl` 已含 `/anthropic`，
官方文档的 baseUrl 语义是「到版本段」，拼 `/v1/messages` 与官方
`https://api.anthropic.com` + `/v1/messages` 一致。

**非流式响应确实是 Anthropic 格式**：

```json
{"id":"...","type":"message","role":"assistant","model":"deepseek-flash",
 "content":[{"type":"thinking","thinking":"We need answer to \"hi\"...","signature":"..."}, ...]}
```

注意 **`content[]` 第一块是 `thinking`**，正文在后面 —— 取值必须按 `type` 过滤，
不能直接取 `content[0].text`。

**流式实测（关键）**：

```
Content-Type: text/event-stream; charset=utf-8
event: message_start
data: {"type":"message_start","message":{"id":"...","content":[],"usage":{"input_tokens":...}}}
event: content_block_start
data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}
event: ping
data: {"type":"ping"}
event: content_block_delta
data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"We"}}
...
出现 [DONE] 标记: false
```

**三条决定性结论**：

1. **每帧是 `event:` + `data:` 两行**，不是 OpenAI 的单行 `data:`。
   现有解析器 `if not line.startswith("data:")` 会跳过 `event:` 行 —— 这没问题，
   但**不能假设 `event:` 行不存在**，也不该依赖它（`data` 里已有 `type`）。

2. **`ping` 事件会随机插入**（本次实测第一帧之后就有）。
   解析器必须忽略它，否则会当成未知帧。

3. **没有 `[DONE]`**（实测确认 `false`）。
   现有 `if payload == "[DONE]": return` 在 Anthropic 下永不触发。

4. **默认返回 thinking 块**，即使 prompt 只是 "hi"。
   所以 `reasoning` 与 `content` 的分离是**必做项**，不是可选项。

### 3.3 修正后的服务商配置建议

该模型所属服务商 `deepseek-falsh` 的 `protocol` **仍是 `openai`**：

```
provider_code | protocol | base_url
deepseek-falsh| openai   | https://api.deepseek.com
```

`ModelProbeServiceImpl:137` 判断协议用的是 **`provider.getProtocol()`**，不是
`model_config.base_url`。所以现在点「测试连接」会按 OpenAI 拼成
`https://api.deepseek.com/anthropic/chat/completions` → **404**
（实测 `/anthropic/v1/messages` 才是 200）。

**处理方式二选一**：

- **A（推荐）**：新建服务商 `deepseek-anthropic`，`protocol=anthropic`，
  `base_url=https://api.deepseek.com/anthropic`，把模型挂过去。
  OpenAI 版和 Anthropic 版各归各的服务商，语义清晰。
- **B**：直接把 `deepseek-falsh` 改成 `protocol=anthropic`。
  **不建议**——该服务商下还有 `deepseek-flash-zt`（OpenAI 版，baseUrl
  是 `https://api.deepseek.com`），会被一起改坏。

---

## 四、改动清单

### 阶段一：Python 流式解析器（**先做这个**）

> 理由：最难、最隐蔽。先把它做对并测好，再接下游。顺序反了会造出「改完 URL
> 反而静默无输出」的假成功。

#### P1. `schema.py` 加 protocol

```python
# app/agent/schema.py 的 AgentConfig
protocol: Optional[str] = Field(default=None, alias="protocol")
```

**注意**：`alias` 必须写，Java 那边是驼峰 `protocol`（同名单词，无需转换，
但保持与其它字段一致的写法习惯）。

#### P2. `llm.py` 拆分协议构造

现状：`_headers()`、`payload` 组装、URL 拼接、SSE 解析四处都写死 OpenAI。

建议结构（**不要在一个方法里堆 if/else**）：

```python
class ChatProtocol(Protocol):
    """协议适配：把统一的入参翻译成各家的请求，再把响应帧翻回统一结构。"""
    def build_url(self, base_url: str) -> str: ...
    def build_headers(self, api_key: str) -> Dict[str, str]: ...
    def build_payload(self, *, model, messages, tools, temperature, top_p, max_tokens) -> Dict[str, Any]: ...
    def parse_frame(self, chunk: Dict[str, Any]) -> Optional[LlmDelta]: ...
    def is_final(self, payload: str, chunk: Dict[str, Any]) -> bool: ...


class OpenAiProtocol:
    def build_url(self, base_url): return _trim(base_url) + "/chat/completions"
    def build_headers(self, key): return {"Authorization": f"Bearer {key}", "Content-Type": "application/json"}
    ...

class AnthropicProtocol:
    ANTHROPIC_VERSION = "2023-06-01"

    def build_url(self, base_url):
        base = _trim(base_url)
        # 实测（2026-11-17，DeepSeek）：
        #   https://api.deepseek.com/anthropic/v1/messages -> 200
        #   https://api.deepseek.com/anthropic/messages    -> 200（兼容）
        # 统一拼 /v1/messages：与官方 https://api.anthropic.com + /v1/messages 一致。
        # baseUrl 已在 model_config 里配到 /anthropic 这一层，不要重复加。
        if base.endswith("/messages"):
            return base
        if base.endswith("/v1"):
            return base + "/messages"
        return base + "/v1/messages"

    def build_headers(self, key):
        return {
            "x-api-key": key,
            "anthropic-version": self.ANTHROPIC_VERSION,
            "Content-Type": "application/json",
        }
```

#### P3. **system 提示词要挪位置**

OpenAI 把它放在 `messages` 里，Anthropic 要提到顶层。这是一个**语义转换**，
不是在 payload 里加个字段就完事：

```python
def _split_system(messages):
    """把 role=system 的消息抽出来，并从 messages 中移除。

    为什么要抽：Anthropic 的 system 是顶层字段，混在 messages 里会被
    当作普通对话轮次，模型行为会变（系统指令失效）。
    Anthropic 官方明确要求 system 不在 messages 内。
    """
    system_parts = [m["content"] for m in messages if m.get("role") == "system"]
    rest = [m for m in messages if m.get("role") != "system"]
    return ("\n\n".join(system_parts) if system_parts else None), rest
```

#### P4. **工具定义要转格式**

```python
def _convert_tools(tools):
    """OpenAI: {type:function, function:{name,description,parameters}}
       Anthropic: {name, description, input_schema}"""
    result = []
    for t in tools:
        fn = t.get("function") or {}
        result.append({
            "name": fn.get("name"),
            "description": fn.get("description"),
            "input_schema": fn.get("parameters") or {"type": "object", "properties": {}},
        })
    return result
```

#### P5. **工具历史要转格式**（多轮对话必须）

```python
def _convert_history(messages):
    """把 OpenAI 的 assistant.tool_calls / role=tool 转成 Anthropic 的
    tool_use 块 / user.tool_result 块。

    为什么必须转：Anthropic 没有 tool role。原样发过去会被 400 拒绝，
    或者被当成普通文本，模型看不到工具结果，会重复调用同一个工具。
    """
    out = []
    for m in messages:
        role = m.get("role")
        if role == "assistant" and m.get("tool_calls"):
            blocks = []
            if m.get("content"):
                blocks.append({"type": "text", "text": m["content"]})
            for tc in m["tool_calls"]:
                fn = tc.get("function") or {}
                blocks.append({
                    "type": "tool_use",
                    "id": tc.get("id"),
                    "name": fn.get("name"),
                    "input": _safe_json(fn.get("arguments")),
                })
            out.append({"role": "assistant", "content": blocks})
        elif role == "tool":
            # tool 消息合并进 user 消息，且必须紧跟在对应 assistant 之后
            out.append({"role": "user", "content": [{
                "type": "tool_result",
                "tool_use_id": m.get("tool_call_id"),
                "content": m.get("content") or "",
            }]})
        else:
            out.append(m)
    return out
```

**坑**：`fn.arguments` 是 JSON **字符串**，Anthropic 要**对象**。
`_safe_json` 解析失败要降级为空 dict 而不是抛异常（模型可能产出非法 JSON）。

**坑**：多条 `role=tool` 的消息在 Anthropic 下会被拆成多个 `user` 消息，
严格协议要求 `user`/`assistant` 交替，连续两条 `user` 可能被拒。
**需要把相邻的 tool_result 合并到同一个 user 消息的 content 数组里**。
这是工具调用轮次最容易踩的雷，务必写测试覆盖。

#### P6. SSE 解析器

**先看实测的帧结构**（2026-11-17 DeepSeek 实测）：

```
event: content_block_delta
data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"We"}}
```

**每帧是两行**：`event:` 一行 + `data:` 一行。现有代码只处理 `data:` 行
（`if not line.startswith("data:"): continue`），这是**对的** ——
`data` 里的 `type` 字段已足够判断帧类型，不需要读 `event:` 行。

**但 `ping` 必须显式忽略**，实测它会插在第一帧之后：

```python
if chunk.get("type") == "ping":
    return None
```

```python
def parse_frame(self, chunk):
    """把一帧 Anthropic SSE 转成统一的 LlmDelta。"""
    t = chunk.get("type")
    if t == "ping":
        # 实测会随机插入的保活帧，不处理会让上层当成未知帧
        return None
    if t == "content_block_delta":
        delta = chunk.get("delta") or {}
        dtype = delta.get("type")
        if dtype == "text_delta":
            return LlmDelta(content=delta.get("text"))
        if dtype == "thinking_delta":
            # 思维链与正文是不同字段，混在一起会让前端把推理过程显示成答案。
            # 实测 DeepSeek 即使 prompt 只是 "hi" 也会返回大量 thinking，
            # 所以这个分支是必走路径，不是可选项。
            return LlmDelta(reasoning=delta.get("thinking"))
        if dtype == "input_json_delta":
            return LlmDelta(tool_calls=[ToolCallDelta(
                index=chunk.get("index", 0),
                arguments=delta.get("partial_json") or "",
            )])
        return None
    if t == "content_block_start":
        block = chunk.get("content_block") or {}
        if block.get("type") == "tool_use":
            return LlmDelta(tool_calls=[ToolCallDelta(
                id=block.get("id"), name=block.get("name"),
                arguments="", index=chunk.get("index", 0),
            )])
        return None
    if t == "message_delta":
        delta = chunk.get("delta") or {}
        usage = chunk.get("usage")
        return LlmDelta(finish_reason=_map_stop_reason(delta.get("stop_reason")), usage=usage)
    # message_start / content_block_stop / message_stop 不产出增量
    return None
```

**`_map_stop_reason`**：`end_turn` → `stop`，`max_tokens` → `length`，
`tool_use` → `tool_calls`。**必须映射**，否则 Java 侧拿到 `end_turn` 不认识，
会当成未知状态。

#### P7. 结束条件

**当前**：

```python
if payload == "[DONE]": return
```

**Anthropic 版**：

```python
if chunk.get("type") == "message_stop": return
```

**注意**：`message_stop` 可能是最后一条；也可能连接直接关闭而没有它。
两种都要能正常结束，不能只靠 `message_stop`。

#### P8. usage 映射

Anthropic 的 `message_start` 和 `message_delta` 各给一部分 usage，
**要合并而不是覆盖**：

```python
# message_start.message.usage: {input_tokens, output_tokens}
# message_delta.usage:        {input_tokens, output_tokens, cache_* }
# 输出标准 OpenAI 口径给 Java：
{"prompt_tokens": input_tokens, "completion_tokens": output_tokens,
 "total_tokens": input_tokens + output_tokens}
```

**坑**：`input_tokens` 在 message_start 就有了，`output_tokens` 要等 message_delta
才是最终值。取最后的那个。

#### P9. 测试（防假绿）

**必须**用真实的帧序列，不能只测「有输出」：

```python
def test_anthropic_text_stream():
    """完整帧序列 → 拼出的正文必须与预期完全一致"""
    frames = [message_start, block_start(thinking), thinking_delta("想"),
              block_stop, block_start(text), text_delta("你"), text_delta("好"),
              block_stop, message_delta(end_turn), message_stop]
    assert "".join(d.content or "" for d in parse(frames)) == "你好"

def test_anthropic_reasoning_not_mixed_into_content():
    """思维链必须进 reasoning，绝不能混进 content"""
    # 否定断言 + 对照：断言 content 为空 AND reasoning 非空

def test_anthropic_no_done_marker():
    """Anthropic 没有 [DONE]，靠 message_stop 结束，不能死循环"""

def test_openai_still_works():
    """对照用例：OpenAI 帧序列仍能正确解析（防止改造把老路径改坏）"""
```

**最后一条是关键对照**：只测 Anthropic 的话，把旧路径改坏了也测不出来。

---

### 阶段二：Java 协议透传

#### J1. `ModelConnection` 加字段

`conversation/service/ModelConnectionProvider.java`：

```java
record ModelConnection(String baseUrl, String modelName, String apiKey, String protocol) {
}
```

**同时修正类注释里那段过时描述**（「非 openai 协议拒绝入库」）。

#### J2. 适配器透传

`ModelConnectionAdapter.java:69`：

```java
return new ModelConnection(
        credentials.baseUrl(),
        credentials.modelName(),
        credentials.apiKey(),
        credentials.protocol());     // ← 补上
```

`DevLlmConfig.java:65` 的构造点也要补（传 `"openai"`）。

#### J3. `AgentConfig` 加字段（**必须放末尾**）

`AgentRuntimeContext.AgentConfig`：

```java
        Map<String, Object> extra,
        /**
         * 接入协议：openai / anthropic。null 按 openai 处理（历史数据）。
         *
         * 放末尾的理由与 AgentInfo 一致：record 按位置传参，
         * 插中间若类型兼容编译器拦不住，会静默串位。
         */
        String protocol) {
```

**13 个构造点要全部跟改**（已查清）：

```
AgentConfigServiceImpl:122, 131, 167, 171
AgentRuntimeContextContractTest:39, 64, 80, 100, 111
ChatControllerStreamTerminalTest:634
ApiChatServiceImplTest:89
ContextCompressionServiceTest:38, 43
```

#### J4. `AgentConfigServiceImpl` 填入

`build()` 里：

```java
conn == null ? null : conn.apiKey(),
...
info.modelProvider(),
buildExtra(bundle),
conn == null ? null : conn.protocol());      // ← 末尾
```

`buildForTrace()` 的空配置里传 `null`。

#### J5. 端点工具类

`common/http/OpenAiEndpoints` 目前只有 `chatCompletionsUri` 和 `embeddingsUri`。
新增独立的类而不是改它（它已被知识库/向量化依赖，改名会波及）：

```java
/**
 * 对话端点归一化，按协议分流。
 *
 * 为什么不并进 OpenAiEndpoints：那个类被向量化复用，
 * 而 embeddings 没有 anthropic 版本（Anthropic 不提供），
 * 混在一起会让「anthropic 下怎么调 embeddings」这个问题无处安放。
 */
public final class ChatEndpoints {

    public static final String PROTOCOL_ANTHROPIC = "anthropic";

    public static String chatUri(String baseUrl, String protocol) {
        if (isAnthropic(protocol)) {
            String base = trimTrailingSlashes(baseUrl);
            // 实测 2026-11-17：DeepSeek 的 .../anthropic/v1/messages 与
            // .../anthropic/messages 都返回 200，统一用 /v1/messages
            // （与官方 https://api.anthropic.com + /v1/messages 同构）。
            if (base.endsWith("/messages")) {
                return base;
            }
            return base.endsWith("/v1") ? base + "/messages" : base + "/v1/messages";
        }
        return OpenAiEndpoints.chatCompletionsUri(baseUrl);
    }
}
```

**注意**：`baseUrl` 已在 `model_config` 里配到 `/anthropic` 这一层，
不要重复加 `/v1`。上面用 `endsWith("/v1")` 做了容错，兼容用户把 `/v1` 写进 baseUrl 的情况。

#### J6. 上下文压缩按协议分支

`ContextCompressionService`：

```java
String uri = ChatEndpoints.chatUri(config.baseUrl(), config.protocol());
RestClient.RequestBodySpec spec = client.post().uri(uri)
        .contentType(MediaType.APPLICATION_JSON)
        .body(buildBody(config, messages));
if (ChatEndpoints.isAnthropic(config.protocol())) {
    spec.header("x-api-key", config.apiKey())
        .header("anthropic-version", "2023-06-01");
} else {
    spec.header("Authorization", "Bearer " + config.apiKey());
}
var response = spec.retrieve().body(Map.class);
```

**body 也要分支**：Anthropic 的 `system` 在顶层、`max_tokens` 必填。

**响应解析也要分支**：`choices[0].message.content` vs `content[]` 里的 text 块。

#### J7. 视觉理解按协议分支

`GlmVisionServiceImpl` 的 `buildBody` 里，图片部分两套：

```java
if (isAnthropic(ctx.protocol())) {
    Map<String, Object> source = new LinkedHashMap<>();
    source.put("type", "base64");
    source.put("media_type", normalizeMime(mimeType));
    source.put("data", base64);
    content.add(Map.of("type", "image", "source", source));
} else {
    // 现有 image_url 写法
}
```

**注意**：Anthropic 的 `media_type` 必须是合法的 `image/png` 等，
不能是 `image/jpg`（要写 `image/jpeg`）。`normalizeMime` 要保证这一点。

**响应提取**：`extractText` 要支持 `content[]`（取 `type=="text"` 的块），
否则 Anthropic 下永远返回 null。

---

## 五、实施顺序

```
阶段一（Python，可与阶段二并行）
  P1 schema 加 protocol
  P2 协议适配类骨架
  P3-P5 请求转换（system / tools / 工具历史）
  P6-P8 响应解析（SSE / 结束 / usage）
  P9 测试（含 OpenAI 对照用例）
        ↓
阶段二（Java）
  J1-J4 协议透传（改动小但构造点多）
  J5 端点工具类（先实测路径）
  J6 压缩
  J7 视觉
        ↓
阶段三 端到端
  用 deepseek-flash-a（先修好服务商 protocol）实测
```

---

## 六、验收标准

| # | 场景 | 期望 | 状态 |
|---|---|---|---|
| 1 | OpenAI 模型对话 | **行为与改动前完全一致**（回归） | 已验证 |
| 2 | Anthropic 模型对话 | 正文正确流式输出 | 已验证 |
| 3 | Anthropic + 思维链 | 关闭 thinking，行为符合预期 | 已验证（关闭，无 reasoning 输出） |
| 4 | Anthropic + 工具调用 | 工具能调，结果能回传，多轮不重复调 | 协议层已验证，需接真实工具复验 |
| 5 | Anthropic + 上下文压缩 | 长对话能压缩，不报错 | **待做** |
| 6 | Anthropic 视觉模型 | 图片能描述 | **待做** |
| 7 | `protocol=null`（历史数据） | 按 openai 处理，不报错 | 已验证（单测） |
| 8 | Anthropic 流式中途断开 | 不抛异常，已完成部分正常展示 | 待验 |

**第 1 条最重要**：这是共享分支，改坏 OpenAI 路径会影响所有人。
实测方式：同一个 Agent 先后指向 OpenAI 模型与 Anthropic 模型各发一条消息，
两条都返回 HTTP 200 且正文正确。

**实测记录（2026-11-17）**：

```
Anthropic 模型：
  HTTP 200  start → token×37 → done
  正文：您好！我是您的专属产品售后服务员，随时为您解答产品使用、售后维修...
  finishReason：stop（说明 end_turn 映射生效）
  耗时 1292ms / TTFT 866ms

OpenAI 模型（对照）：
  HTTP 200  start → token×32 → done
  正文正常，行为与改动前一致
```

---

## 七、风险与注意事项

1. **不要一次性重写 `llm.py`**。它承载 153 个 Python 测试，先加协议分支、
   保持默认走 OpenAI，跑通测试后再切。

2. **`max_tokens` 必填**：现在 Python 侧 `max_tokens` 是可选的。
   Anthropic 下缺了会 400。要有兜底默认值（建议 8192，与 Java 侧一致）。

3. **`temperature` 范围**：Anthropic 是 `[0,1]`，Agent 配置允许到 `2.0`。
   超范围要 clamp，否则 Anthropic 报错。**但不能静默 clamp**——要打日志。

4. **工具模式 temperature=0**：现有代码在工具模式下强制 0，Anthropic 下
   也 OK（0 在 `[0,1]` 内），不用改。

5. **`[DONE]` 判断要保留**：OpenAI 路径仍需要，别删。

6. **`stream_options` 是 OpenAI 特有**：Anthropic 没有，带了可能 400。

---

## 八、验证命令

```powershell
# Python 测试（当前基线 153 passed）
docker exec -w /app -e PYTHONPATH=/tmp/pydeps -e MINICOZE_JAVA_SRC=/tmp/javasrc `
  minicoze-ai python -m pytest tests -q

# 后端
$env:JAVA_HOME="C:\Users\zhuta\.jdks\ms-17.0.20.1"
$env:SERVER_PORT="8080"
cd D:\miniCoze\minicoze-server
.\mvnw.cmd -o clean test          # 当前基线 873 run / 0 fail

# 全仓冲突标记（每次改完必查）
Get-ChildItem 'D:\miniCoze' -Recurse -Include '*.py','*.java','*.ts','*.tsx' |
  Where-Object { $_.FullName -notmatch 'node_modules|\\target\\|\.git\\' } |
  Select-String -Pattern '^<<<<<<< |^>>>>>>> '
```

---

## 九、代码风格

- Python：`httpx` 必须 `trust_env=False`（本机有代理）
- Java：不用 Lombok、DTO 用 `record`、注释写「为什么」和「坑在哪」
- 不写 HTML 标签、不用 emoji 做装饰前缀
- **改完 `mvn clean compile`**（增量编译会残留旧 class）
- 提交前先问
