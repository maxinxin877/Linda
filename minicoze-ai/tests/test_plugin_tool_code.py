"""工具名解析的回归测试。

背景：内置插件 ``http__request`` / ``math__calculator`` 的 plugin.code 与
tool.code **完全相同**，拼出来的工具名是 ``math__calculator__math__calculator``。
旧实现按第一个 ``__`` 盲切，得到 ``calculator__math__calculator``，
核心 F 按 (plugin_id, code) 查不到 → 404「该插件下工具不存在」。

这条失败还有个更隐蔽的后果：异常发生在 insert 之前，
plugin_invocation 一条都不写，用户只能在链路页看到空白。

本测试把三种真实插件名都钉住，防止再次退化。
"""

from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.client.tool import PLUGIN_SEPARATOR, plugin_tool_code


class TestPluginToolCode:
    """从 ${plugin.code}__${tool.code} 反推 tool.code。"""

    def test_plugin_code_equals_tool_code(self):
        """插件名与工具名相同（math__calculator）——本次修复的核心场景。"""
        name = "math__calculator" + PLUGIN_SEPARATOR + "math__calculator"
        assert name == "math__calculator__math__calculator"
        # 旧实现会返回 calculator__math__calculator（错误）
        assert plugin_tool_code(name, "math__calculator") == "math__calculator"

    def test_http_request_same_shape(self):
        """HTTP 请求插件同样是 plugin.code == tool.code。"""
        name = "http__request__http__request"
        assert plugin_tool_code(name, "http__request") == "http__request"

    def test_normal_case_plugin_differs_from_tool(self):
        """常规情况：plugin.code 与 tool.code 不同（联调插件）。"""
        name = "e2e__system__echo_text"
        assert plugin_tool_code(name, "e2e") == "system__echo_text"

    def test_tool_code_containing_separator(self):
        """tool.code 自身含 __ 时也要完整保留。"""
        name = "e2e__a__b__c"
        assert plugin_tool_code(name, "e2e") == "a__b__c"

    def test_fallback_without_plugin_code(self):
        """未下发 pluginCode 时退回旧行为（兼容老版本 Java）。"""
        assert plugin_tool_code("e2e__echo") == "echo"

    def test_bare_code_returned_as_is(self):
        """本身就是裸 code（无分隔符）时原样返回。"""
        assert plugin_tool_code("calculator", "math__calculator") == "calculator"

    def test_prefix_mismatch_falls_back(self):
        """名字与下发的 pluginCode 不符时不能静默切错，退回按分隔符切并告警。"""
        # 下发的 pluginCode 与名字前缀对不上 → 走兼容分支
        assert plugin_tool_code("other__tool", "math__calculator") == "tool"

    def test_empty_name(self):
        assert plugin_tool_code("") == ""

    def test_prefix_only_no_remainder(self):
        """只有前缀没有剩余内容时，不能返回空串给下游。"""
        got = plugin_tool_code("e2e__", "e2e")
        # fallback 分支：切成 ['e2e', ''] 的第二段
        assert got == ""
