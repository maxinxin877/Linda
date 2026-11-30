# 三语言 SDK 示例工程

三个**能直接跑起来**的独立工程，不是 README 里的片段。

| 目录 | 语言 | 运行方式 |
|---|---|---|
| `python-demo/` | Python 3.8+ | `python main.py` |
| `node-demo/` | Node.js 18+ | `node main.mjs` |
| `java-demo/` | Java 17+ | `mvn compile exec:java` |

每个工程都演示同样四件事：同步调用、流式调用、引用与用量打印、错误处理。
三个工程的输出格式一致，方便横向比对「同一句话在三种语言里分别长什么样」。

---

## 前置：后端与 Key

```powershell
# 1. 起后端
cd minicoze-server
$env:ALIYUN_OSS_ACCESS_KEY_ID='dev-placeholder'
$env:ALIYUN_OSS_ACCESS_KEY_SECRET='dev-placeholder'
$env:MODEL_API_KEY_AES_KEY='MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY='
mvn spring-boot:run
```

```text
# 2. 建一把 Key：http://localhost:3000/app/keys → 新建 Key
#    想测不带 agentId 的新地址（/v1/agents/run），建 Key 时要选一个已发布智能体；
#    想测带 ID 的旧地址（/v1/agents/{id}/run），可以不选，把 ID 传给 SDK。
```

```powershell
# 3. 三处都要用同一组环境变量
$env:MINICOZE_BASE_URL='http://localhost:8080/api'
$env:MINICOZE_API_KEY='sk-你的Key'
```

---

## 一个所有示例都会踩的坑：`run()` 返回的是信封

三种语言的 `run()` 返回值**不是**直接的回答对象，而是完整信封：

```json
{ "code": 0, "message": "success", "data": { "content": "..." }, "traceId": "..." }
```

| 语言 | 取回答 |
|---|---|
| Python | `resp["data"]["content"]` |
| Node.js | `resp.data.content` |
| Java | `resp.content()` |

**Java 是例外**：SDK 在构建 `RunResponse` 时已经把 `data` 拆出来了，
所以 Java 直接 `resp.content()`、`resp.usage()`，不用再点一层。
这是三语言里唯一不对齐的地方，写代码时注意。

流式调用不受影响，三种语言都是逐帧回调，回调参数里直接就是该帧的载荷。

---

## 各工程怎么跑

### Python

```powershell
cd sdk/demo/python-demo
pip install -r requirements.txt
pip install -e ../../python/minicoze-sdk-python
$env:MINICOZE_API_KEY='sk-你的Key'
python main.py
```

### Node.js

```powershell
# 先构建 SDK —— dist/ 不入库，跳过这步 import 会失败
cd sdk/node/minicoze-sdk-node
npm install
npm run build

cd ../../demo/node-demo
npm install
$env:MINICOZE_API_KEY='sk-你的Key'
node main.mjs
```

### Java

```powershell
# 先装 SDK 到本地仓库，demo 的 pom 通过坐标依赖它
cd sdk/java/minicoze-sdk-java
mvn install -DskipTests

cd ../../demo/java-demo
$env:MINICOZE_API_KEY='sk-你的Key'
mvn compile exec:java
```

---

## 自测是否真的通了

三个工程的判定标准一样：

1. 同步调用打印出一段回答 —— 内容来自模型，不是空串
2. 流式调用**逐字**往外蹦，不是最后一次性输出
3. `tokens=` 后面是数字，不是 `None` / `null` / `undefined`
4. 故意把 `MINICOZE_API_KEY` 改成 `sk-invalid`，应打印 `401` 与 `40100`，而不是抛栈退出

第 4 条是检查错误处理有没有写对。跑通了但错误处理是抛裸异常，说明只抄了主路径。
