# common —— 基础层：全员共用，禁止塞业务

## 准入规则（详见 `docs/09-后端包结构改造方案.md` §3.2）

1. **子包白名单**：本目录下只允许存在 `constant/`、`model/`、`exception/` 三个子包。
   新增其它子包必须先在群里说明用途并登记。
2. **业务代码禁止进入**：任何 `*Controller` / `*Service` / `*ServiceImpl` /
   `*Mapper` / `*Entity` 都**不允许**放进 `common`。这些一律放各自的业务模块包。
3. **`common/model` 只放跨端契约对象**：`CurrentUser`、`PluginToolResult`、
   `AgentStreamEvent` 这类多个模块共用的对象才放这里。
   **业务 VO 一律放模块内的 `vo/`。**
   跨模块异常基类 `BusinessException` 例外，它在 `common/exception/`
   （`auth` / `agent` / `knowledge` / `security` 共用），与 `GlobalExceptionHandler`
   分隔在同一层的两个位置，避免「异常定义」与「异常翻译」混放。
4. **判定流程**：
   - 只被一个模块使用 → 放该模块内
   - 两个及以上模块使用 → 放 `common`（需走上述登记）
   - 判不准 → 先放模块内。**上移是安全的，复制会产生重复类。**

## 现有内容

| 文件 | 说明 |
| --- | --- |
| `Result.java` | 统一响应结构 `{code, message, data}` |
| `ErrorCode.java` | 业务错误码枚举 |
| `GlobalExceptionHandler.java` | 全局异常处理 |
| `constant/` | 常量（`TraceConstants` 等） |
| `model/` | 跨端契约对象（`CurrentUser`、`AgentStreamEvent` 等） |
| `exception/` | 跨模块异常基类 `BusinessException` |