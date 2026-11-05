"""📦 模块层：知识库检索（核心 B 的调用门面）。

职责边界：把 :mod:`app.client.knowledge` 的协议细节翻译成语义化结果，
让 :mod:`app.agent.runtime` 不必理解 Java 的响应格式。

⚠️ **本模块只被 agent 编排调用**，不直接暴露 HTTP 路由 ——
知识库检索是「工具」而非「接口」，由模型决定何时调用。
"""

from __future__ import annotations
