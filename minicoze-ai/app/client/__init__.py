"""🔒 基础层：出站 HTTP 封装（调 Java / 核心 B 等内部服务）。

子包白名单：只允许 ``example_client.py``（骨架示例，**不是业务**）。
任何模块**不得修改本目录的内部结构**，新增出站封装请先登记再添加。禁止在此写业务逻辑。

新增 client 时的两条硬性协议（详见 ``example_client.py``）：
① 继承 ``core.trace.TraceAsyncClient`` 或用 ``traced_client()`` —— 否则 trace 链路断；
② 回调 ``/internal/**`` 必须带 ``X-Service-Token``，否则 401。
"""
