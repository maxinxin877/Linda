"""自定义 HTTP 工具的执行器。

Java 侧在建工具时把请求配置存进 ``plugin_tool.http_config``，调用时随请求体
以 ``definition`` 一起下发到 ``/ai/tools/{code}/invoke``。这里负责按这份配置
发一次真实请求，并把模型给的参数分配到 URL / query / body 三处。

为什么配置由 Java 下发、不在这里回查数据库：
    Python 侧是纯执行面，没有任何数据库连接。让执行面再去读一次数据源，
    就多了一份 schema 认知，两边一旦对不齐会出现「Java 认为工具正常、
    Python 认为工具不存在」的分裂。单一数据源在 Java，执行面只收成品。

为什么不复用 ``plugin_tools.HttpRequestTool``：
    那个工具的 url 来自模型参数（``args["url"]``）。模型可以被提示注入诱导，
    等于让用户输入决定服务端去访问哪个地址。自定义工具的 url 来自用户在表单里
    配置、落库、由服务端取出，模型只能填占位符对应的那段值 —— 这是两者安全
    模型的分水岭，不能合并成一条执行路径。
"""

import re
from typing import Any, Dict, Set, Tuple
from urllib.parse import quote

import requests

#: 与 plugin_tools 的会话同一条理由：本机与 CI 常注入 HTTP_PROXY/HTTPS_PROXY，
#: requests 默认会读环境代理，请求被转发到代理上表现为超时或连到错误目标，
#: 且很难从日志看出来。这里同样关掉 trust_env。
_session = requests.Session()
_session.trust_env = False

#: URL 里的占位符，形如 https://api.example.com/weather/{city}
_PLACEHOLDER = re.compile(r"\{([A-Za-z0-9_\-]+)\}")

#: 没有 body 的方法：参数一律走 query，不做 body 拼接
_BODYLESS_METHODS = {"GET", "HEAD", "DELETE"}

#: 外层 Java 的读超时是 20s，这里再高没有意义（外层会先放弃）
_MAX_TIMEOUT_SECONDS = 20.0


def _render_url(template: str, args: Dict[str, Any]) -> Tuple[str, Set[str]]:
    """把 ``{city}`` 这类占位符替换成入参值。

    Returns:
        (成品 URL, 被占位符消费掉的参数名集合)

    占位符的值必须 URL 编码：它来自模型，允许包含 ``/``、``../``、``?`` 等字符，
    直接拼进去会改变 URL 结构（路径穿越、参数注入）。
    """
    consumed: Set[str] = set()

    def replace(match: "re.Match[str]") -> str:
        key = match.group(1)
        if key not in args:
            raise ValueError("URL 占位符 {" + key + "} 没有对应的入参")
        consumed.add(key)
        return quote(str(args[key]), safe="")

    return _PLACEHOLDER.sub(replace, template), consumed


def invoke_custom_http(definition: Dict[str, Any], args: Dict[str, Any]) -> Dict[str, Any]:
    """按 definition 发起一次真实 HTTP 请求。

    Raises:
        ValueError: 定义不完整（url 缺失、占位符对应的入参缺失）
        RuntimeError: 网络层失败（连不上、超时、TLS 错误）
    """
    if not isinstance(definition, dict):
        raise ValueError("缺少工具定义")

    url_template = definition.get("url") or ""
    if not url_template:
        raise ValueError("工具未配置请求地址")

    method = str(definition.get("method") or "GET").upper()
    headers = dict(definition.get("headers") or {})
    timeout_ms = definition.get("timeoutMs") or 10000

    url, consumed = _render_url(url_template, args)

    # 剩余参数按声明分配。两个声明都不给时按方法推默认去向：
    # GET/DELETE 放 query，POST/PUT/PATCH 放 body —— 这是绝大多数接口的惯例，
    # 让"只想快速接一个接口"的用户不必一上来就填两个数组。
    unused = {key: value for key, value in args.items() if key not in consumed}
    query_keys = definition.get("queryParams")
    body_keys = definition.get("bodyParams")

    if query_keys is None and body_keys is None:
        if method in _BODYLESS_METHODS:
            params, body = unused, {}
        else:
            params, body = {}, unused
    else:
        query_set = set(query_keys or [])
        body_set = set(body_keys or [])
        params = {key: value for key, value in unused.items() if key in query_set}
        body = {key: value for key, value in unused.items() if key in body_set}

    if body and not any(name.lower() == "content-type" for name in headers):
        headers["Content-Type"] = "application/json"

    timeout = min(max(float(timeout_ms) / 1000.0, 1.0), _MAX_TIMEOUT_SECONDS)

    try:
        response = _session.request(
            method,
            url,
            params=params or None,
            json=body or None,
            headers=headers or None,
            timeout=timeout,
        )
    except requests.RequestException as exc:
        raise RuntimeError("请求失败: " + str(exc)) from exc

    try:
        payload: Any = response.json()
    except ValueError:
        # 非 JSON 响应（HTML 错误页、纯文本）原样截断返回，不抛异常：
        # 已经拿到状态码就说明这次调用跑通了，内容形态由对方接口决定，不是我们的错
        payload = response.text[:2000]

    return {
        "status_code": response.status_code,
        "body": payload,
    }
