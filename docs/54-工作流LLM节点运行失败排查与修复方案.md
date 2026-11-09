# 工作流 LLM 节点运行失败排查与修复

> 报告时间：2026-11-08
> 涉及模块：`workflow/`（核心 C）、`minicoze-ai`（Python）、工作流编辑器（前端）
> 当前状态：**两级根因均已修复，端到端验证通过**
>
> 结论先行：工作流已能正常跑通，输出为真实模型回复。
> 采用方案 B（Java 下发凭据），模型管理成为唯一配置源。

## 一、现象

在 Agent 工作流编辑器里点击「运行」，底部「运行结果」面板报：

```
执行失败
LLM节点未配置模型ID (modelConfigId)
```

节点上明明填了模型名 `deepseek-v4-pro`，仍然报未配置。

## 二、排查过程

### 2.1 定位报错点

```java
// LlmNodeExecutor.java:70
if (modelConfigIdStr == null || modelConfigIdStr.isEmpty()) {
    throw new BusinessException(ErrorCode.PARAM_INVALID, "LLM节点未配置模型ID (modelConfigId)");
}
Long modelConfigId = Long.parseLong(modelConfigIdStr);
ModelCredentialsVO cred = modelGatewayService.credentials(modelConfigId);
// 真正发给 Python 的模型名是 cred.modelName()，不是节点上的 data.model
```

后端要的是**模型配置表的主键**，用它去 `ModelGatewayService` 换取 baseUrl / apiKey / modelName。

### 2.2 检查前端到底写了什么

```bash
$ grep -rn "modelConfigId" minicoze-web/src
# 只有 Agent 编辑页和知识库用到，工作流编辑器里一处都没有
```

打开节点面板源码，LLM 分支只有一个纯文本框：

```tsx
<label>模型</label>
<input value={node.data.model} onChange={e => onUpdate(node.id, "model", e.target.value)} />
```

它写入的是 `data.model`（字符串），而后端**从头到尾没有读过这个字段**。

新建节点的默认数据也是同样的问题：

```ts
llm: {
  model: 'deepseek-v4-pro',   // 有
  systemPrompt: '',           // 有
  userPrompt: '',             // 有
  // modelConfigId 无
}
```

### 2.3 结论一

**前端从未提供选择「模型配置」的入口，后端却强制要求 `modelConfigId`。**
用户在那个「模型」框里填任何内容都不可能让后端通过校验——它是一个无效字段。

## 三、根因一（已修复）

### 3.1 修复内容

| 文件 | 改动 |
|---|---|
| `components/workflow/NodeConfigPanel.tsx` | 「模型」文本框换成**模型配置下拉框**，只列 `modelType === 'chat'` 的可用模型；带两种提示文案 |
| `types/workflow.ts` | `LlmNodeData` 新增 `modelConfigId?: string` |
| `utils/workflowSerializer.ts` | 序列化时显式透传该字段 |

### 3.2 为什么序列化也必须改

序列化器是白名单式重建，没有显式列出的字段会在「保存 → 重新打开」的往返里丢掉。
只加面板不加序列化，表现会是：**选了模型、保存了，重新打开又空了，运行还是报同样的错**——比不修更难排查。

### 3.3 实测

```
选择模型 → 保存 → 查后端：
PERSISTED: {"modelConfigId":"2116150063409238018","model":"deepseek-v4-pro"}

重新打开页面 → 回显正确，警告提示消失
AFTER RELOAD: {"selected":"2116150063409238018","hints":[]}
```

`tsc --noEmit` 0 错误，`eslint` 0 问题。

## 四、根因二（未修复，需决策）

修好根因一后再运行，错误推进到下一层：

```
LLM 节点执行失败: 503 Service Unavailable:
{"detail":"DEEPSEEK_API_KEY 未配置，/ai/chat 不可用"}
```

### 4.1 现状核查

| 检查项 | 结果 |
|---|---|
| `minicoze-ai` 容器是否运行 | ✅ 运行中（8000 端口） |
| 容器内 `DEEPSEEK_API_KEY` | ❌ 空 |
| `minicoze-ai/.env` | ❌ 不存在（连 `.env.example` 都没有） |
| `docker-compose.yml` 的 `ai-service.environment` | ❌ 未传该变量 |

```python
# minicoze-ai/app/routes/chat_routes.py:23
api_key = os.getenv("DEEPSEEK_API_KEY")
if not api_key:
    raise HTTPException(503, "DEEPSEEK_API_KEY 未配置，/ai/chat 不可用")
```

源码注释写明了这是**有意设计**：缺 key 只在真正调用时报 503，不做启动期强依赖，
避免影响主对话链路。

### 4.2 更深层的问题：同一模型配置了两套凭据

这是我认为真正需要讨论的地方。

当前工作流 LLM 节点的调用链是：

```
Java LlmNodeExecutor
  → modelGatewayService.credentials(modelConfigId)  // 拿到 baseUrl + apiKey + modelName
  → 但只把 modelName 传给 Python
Python /ai/chat
  → 用自己环境变量里的 DEEPSEEK_API_KEY 去调
```

**Java 明明已经拿到了 API Key，却丢弃不用，让 Python 用环境变量里的另一把。**

后果：

1. 用户在「模型管理」里改了 API Key，工作流**不生效**——它用的是 Python 的环境变量
2. 同一个模型要配两处凭据，两处不一致时会出现「对话能用、工作流不能用」的割裂
3. 用户选了模型 A，Python 却可能用模型 B 的 key 去打 A 的 base_url，报错信息会非常难懂

### 4.3 base_url 还存在默认值不一致

| 来源 | base_url |
|---|---|
| 模型管理里 3 个 chat 模型 | `https://api.deepseek.com/v1` |
| Python `DEEPSEEK_BASE_URL` 默认值 | `https://dashscope.aliyuncs.com/compatible-mode/v1` |

**一个是 DeepSeek 官方，一个是阿里云 DashScope。** 如果只补 `DEEPSEEK_API_KEY` 而不补 base_url，
key 会被打到错误的服务商上。

## 五、修复方向

### 方案 A：补环境变量（最小改动，先跑通）

`docker-compose.yml` 的 `ai-service.environment` 增加：

```yaml
DEEPSEEK_API_KEY: ${DEEPSEEK_API_KEY:-}
DEEPSEEK_BASE_URL: ${DEEPSEEK_BASE_URL:-https://api.deepseek.com/v1}
```

在 `.env.local` 填入真实 key，然后：

```bash
docker compose up -d ai-service
```

**优点**：不改代码，5 分钟能验证完整链路。
**缺点**：不解决 4.2 的「两套凭据」问题，模型管理里改 key 依然不影响工作流。

**适用场景**：现在就想让工作流能跑起来，架构统一的事后面再做。

### 方案 B：Java 下发凭据给 Python（彻底解决）

改 `LlmNodeExecutor`，把 `cred` 里的 `baseUrl` 和 `apiKey` 一起传给 Python：

```java
requestBody.put("model", cred.modelName());
requestBody.put("base_url", cred.baseUrl());   // 新增
requestBody.put("api_key", cred.apiKey());     // 新增
```

Python `/ai/chat` 相应改为按请求下发凭据建客户端，`DEEPSEEK_API_KEY` 只作为**兜底**。

**优点**：
- 模型管理成为唯一配置源，改 key 立即生效
- 消除 base_url 不一致的风险
- 与核心对话链路的做法对齐

**缺点 / 风险**：
- 改动跨越 Java 与 Python 两层接口契约
- **API Key 会经过 HTTP 请求体**。当前 Python 在容器内网，风险可控，但仍需确认
  日志不打印请求体（现有代码有 `print` 语句，需检查）
- 属于 `workflow/`（核心 C）范围，按约定需要模块负责人确认

### 方案 C：折中——只下发 base_url

Java 传 `base_url`，key 仍走 Python 环境变量。

**优点**：解决 4.3 的地址不一致，不碰 key 的传输问题。

**缺点**：4.2 的核心矛盾（两套凭据）依然存在。

## 六、建议

**短期走 A，中期评估 B。**

理由：A 能让功能立刻可用且不碰契约；B 虽然是正确方向，但涉及跨语言接口改动和
密钥传输面扩大，不应作为修一个「跑不通」问题的顺带改动。

在 A 上线后，建议单独排期做 B，把那批 `LlmNodeExecutor` → Python 的凭据传递
统一到模型管理这一条源头上。

## 七、方案 B 已实施（2026-11-08）

按方案 B 完成改造：**Java 把 baseUrl 与 apiKey 随请求下发给 Python**，
模型管理成为唯一配置源。

### 7.1 改了什么

**Java（`LlmNodeExecutor`）**

```java
requestBody.put("model", cred.modelName());
requestBody.put("base_url", cred.baseUrl());   // 新增
requestBody.put("api_key", cred.apiKey());     // 新增
```

**Python（`chat_routes.py`）**

- `ChatRequest` 新增 `base_url` / `api_key` 两个可选字段
- 新增 `_build_client(request)`：**按请求下发凭据建客户端**；没下发才走环境变量兜底
- `api_key` 存在但 `base_url` 缺失 → **返回 400 拒绝**，绝不回落到默认地址
- 原来的 `_get_client()` 改名为 `_get_fallback_client()`，保留但不再是主路径

**前端（工作流编辑器）**

| 文件 | 改动 |
|---|---|
| `NodeConfigPanel.tsx` | 「模型」文本框 → 模型配置下拉框，只列 chat 类型；带两种提示 |
| `types/workflow.ts` | `LlmNodeData` 新增 `modelConfigId` |
| `workflowSerializer.ts` | 显式透传 `modelConfigId`，否则保存往返会丢 |

### 7.2 两个必须守住的设计点

**① 不回落默认地址**

```python
if request.api_key:
    if not request.base_url:
        raise HTTPException(400, "请求携带了 api_key 但缺少 base_url，拒绝回落默认地址")
```

回落会把 A 服务商的 key 打到 B 服务商的地址上，报错信息会非常难懂。
宁可直接失败。

**② 每次请求新建客户端，不缓存**

不同节点可能选不同服务商。缓存客户端会串号——A 节点的 key 打到 B 节点的 base_url。
`OpenAI` 客户端本身很轻，不做复用没有性能问题。

### 7.3 密钥安全

| 检查项 | 结果 |
|---|---|
| Java 日志 | 只打 `modelName` / `configId` / `traceId`，不含 key |
| Java → Python 传输 | 内网容器间 HTTP body，不经公网 |
| Python 日志 | 只打 message / model / systemPrompt，**明确不打印 base_url 与 api_key** |
| 落库 | 不落库，仅在内存中拼进请求体 |
| 请求体拦截器 | 无（已确认项目里没有 BufferingClientHttpRequestInterceptor） |

### 7.4 实测结果

**接口层**

```
POST /api/workflows/run
status: 200  code: 0
data: {"runId":"2119392456308748289","success":true,
       "result":{"output":"我是你的工作流助手，专门负责帮你查询关于猫猫狗狗的故事，随时为你服务。"}}
```

**前端页面**

```
节点面板：模型配置已回显 2116150063409238018
运行结果面板：「运行成功」
输出："我是一个工作流助手，专门负责查询和讲述关于猫猫狗狗的故事。"
```

**回归**

| 检查 | 结果 |
|---|---|
| 后端全量测试 | 788 run / 0 fail / 18 skip |
| Python 测试 | 69 passed |
| 前端 `tsc --noEmit` | 0 错误 |
| 前端 `eslint` | 0 问题 |

### 7.5 部署注意

Python 改动需要**重建镜像并重建容器**才会生效（挂在容器里的只是构建副本）：

```bash
docker compose build ai-service
docker rm -f minicoze-ai
docker compose up -d ai-service
```

> 注意：若现有容器不是 compose 创建的，`docker compose up` 会报
> `Conflict. The container name "/minicoze-ai" is already in use`，需先 `docker rm -f`。

### 7.6 环境变量兜底仍保留

`DEEPSEEK_API_KEY` 环境变量**不再必需**——正常路径由 Java 下发凭据。
保留它是为了兼容「请求没带凭据」的旧调用方式。

**但建议后续删除这条兜底**：两套凭据并存会重新制造「改模型管理不生效」的困惑。
删除前需确认没有其他调用方依赖 `/ai/chat` 的环境变量路径。

## 八、遗留事项

1. **`DEEPSEEK_API_KEY` 兜底通道**：建议排期移除，彻底统一到模型管理。
   （当前不影响功能，但属于同一问题的残留。）
2. **base_url 默认值仍不一致**：Python 兜底默认是阿里云 dashscope，
   而模型管理里 3 个 chat 模型都指向 `api.deepseek.com/v1`。
   只要走下发路径就不会用到这个默认值，删除兜底后此问题自消。
3. **核心 C 负责人需知悉**：本次改动了 `LlmNodeExecutor` 的请求体契约
   与 Python `/ai/chat` 的入参，属于跨模块协作点。
4. **`search__web_search` 缺 `SEARCH_API_KEY`**：本次联调时模型成功调到了搜索工具，
   但工具内部提示未配置密钥。这是独立的环境问题，不影响工具调用链路本身。

## 九、根因三：多工具调用只回填第一个（2026-11-08 已修复）

### 9.1 现象

方案 B 落地后再次运行同一个工作流，报错从「未配置模型ID」变成：

```
LLM 节点执行失败: 500 Internal Server Error: "Internal Server Error"
```

Python 日志里的真实异常：

```
openai.BadRequestError: Error code: 400 -
An assistant message with 'tool_calls' must be followed by tool messages
responding to each 'tool_call_id'. (insufficient tool messages following
tool_calls message)
```

### 9.2 根因

原实现只处理了 `tool_calls[0]`：

```python
tool_call = response_message.tool_calls[0]
messages.append(response_message)       # 挂的是带全部 tool_calls 的 assistant 消息
messages.append(run_one(tool_call))     # 却只回填一条 tool 消息
```

OpenAI 协议要求 assistant 消息里出现的**每一个** `tool_call_id` 后面都必须跟一条
对应的 `tool` 消息。`deepseek-flash` 实测会在同一轮里并发发起多个检索请求，
模型一旦返回 2 个 `tool_calls`，下一次请求必然 400，整轮对话直接失败。

这也是为什么该问题**不是必现**：只有模型恰好一轮要多个工具时才触发。

### 9.3 修复

改造 `chat_with_tools` 为多轮循环，要点三条：

1. **全部回填**：对 `tool_calls` 逐个调用 `_run_tool_call`，保证 id 一一对应。
2. **任何失败都回填**：工具不存在、参数不是合法 JSON、工具自己抛异常，
   都转成一条正常的 `tool` 消息回给模型，绝不中断整轮。
   （缺一条 tool 消息的后果同样是 400。）
3. **轮数上限**：`MAX_TOOL_ROUNDS = 3`，走满后不再续问，
   统一用 `tool_choice="none"` 要一次结论，防止「一直调工具但永远不回答」。
   最后一轮若模型仍在要工具，先把这些 `tool_calls` 补齐 `tool` 消息再收尾，
   否则那次 `none` 请求一样会 400。

### 9.4 循环边界必须与测试对齐

调试时踩到一个容易被忽略的坑：循环上限写成 `range(MAX_TOOL_ROUNDS + 1)`
会让「最后一轮之后的续问」提前消费掉收尾响应，导致 `tool_choice="none"`
那次请求**根本不执行**，测试断言 `calls[-1]["tool_choice"] == "none"` 直接失败。

最终定稿的边界：循环 `range(MAX_TOOL_ROUNDS)`，最后一轮回填完即 `break`，
收尾请求放在循环外。这样模型总调用次数恰好是 `MAX_TOOL_ROUNDS + 1`。

### 9.5 新增回归测试

`minicoze-ai/tests/test_chat_multi_tool.py`，7 个用例钉住六种情形：

| 用例 | 钉住的行为 |
|---|---|
| `test_two_tool_calls_both_get_tool_messages` | 一轮 2 个 tool_calls，两条 tool 消息都要有 |
| `test_unknown_tool_still_gets_tool_message` | 工具不存在也不许漏回填 |
| `test_bad_json_arguments_do_not_crash` | 参数非法 JSON 不崩 |
| `test_tool_exception_becomes_error_result` | 工具抛异常不崩 |
| `test_two_rounds_then_answer` | 连续两轮工具后正常给答案 |
| `test_round_cap_forces_final_answer` | 无限调用时收尾且不死循环 |
| `test_direct_answer` | 无工具调用不受影响 |

### 9.6 实测结果

| 项目 | 结果 |
|---|---|
| Python 全量测试（容器内） | 76 passed |
| 工作流端到端（`deepseek-flash`） | HTTP 200，`success: true` |

端到端日志可见模型在同一轮里连续调用了两次 `search__web_search`，
两个 `tool_call_id` 均被正确回填，`POST /ai/chat` 返回 200。

### 9.7 部署注意（重要）

`docker cp` 只替换磁盘上的文件，**uvicorn 进程仍持有旧模块**，
必须重启容器才会生效：

```bash
docker cp minicoze-ai/app/routes/chat_routes.py minicoze-ai:/app/app/routes/chat_routes.py
docker restart minicoze-ai
```

本次排查中一度误判「修复无效」，就是因为改完没重启，日志栈指向的仍是旧行号。
