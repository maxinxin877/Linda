"""📦 模块层：Agent 运行时（核心 E 对话链路的推理侧）。

职责边界：只跑模型循环与工具调度，**不查库、不写库**。
三张表（conversation / message / agent_trace）全部由 Java 侧落库。
依赖方向：router → service → runtime → (client / schema)
"""
