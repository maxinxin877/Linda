"""日志配置：标准 logging，不引入 loguru 等第三方库。

规格与 Java 侧 logback-spring.xml 对齐（50MB / 保留 14 份 / 按天+大小双条件滚动）。
对齐理由与取舍详见 docs/12 §8；唯一刻意不一致的是日志不可写时的行为，见 setup_logging。
"""

import logging
import os
import sys
from logging.handlers import TimedRotatingFileHandler

from app.core.config import settings

LOG_FORMAT = "%(asctime)s %(levelname)s [%(name)s] %(message)s"

#: 已挂过 FileHandler 的标记，避免重复 setup 时叠加多个 handler
_FILE_HANDLER_MARK = "_minicoze_file_handler"


class _SizeAndTimeRotatingFileHandler(TimedRotatingFileHandler):
    """按「天 + 大小」双条件滚动的 handler（对齐 logback SizeAndTimeBasedRollingPolicy）。

    🔴 **必须子类化的原因**：stdlib 两个现成 handler 都不满足。
    ``RotatingFileHandler`` 没有 ``when`` 参数（只能按大小滚，一个文件会混多天）；
    ``TimedRotatingFileHandler`` 的 ``maxBytes`` 在 3.13 是**死属性** ——
    ``shouldRollover()`` 源码里只比较时间、完全不读它，设了不生效。
    """

    def shouldRollover(self, record: logging.LogRecord) -> bool:
        if int(record.created) >= self.rolloverAt:  # 按天
            return True
        if self.maxBytes > 0:  # 按大小
            try:
                self.stream.seek(0, os.SEEK_END)  # type: ignore[arg-type]
                if self.stream.tell() + len(self.format(record)) >= self.maxBytes:  # type: ignore[union-attr]
                    return True
            except (OSError, ValueError):
                pass  # 取不到大小就退化成纯按天，不能因统计失败而丢日志
        return False

    def doRollover(self) -> None:
        """先关闭旧流再让父类改名归档。

        父类假设 ``self.stream`` 已关闭；若文件流仍开着，
        **Windows 上会因文件被占用导致改名失败**。
        """
        if self.stream:
            self.stream.close()
            self.stream = None  # type: ignore[assignment]
        super().doRollover()


def _build_file_handler() -> logging.Handler | None:
    """构造文件 handler；任何失败都返回 None，由调用方决定降级或中止。"""
    path = settings.log_file
    try:
        # handler 不会自建父目录。exist_ok=True 让多 worker 并发初始化不报错。
        os.makedirs(os.path.dirname(os.path.abspath(path)) or ".", exist_ok=True)
        handler = _SizeAndTimeRotatingFileHandler(
            path,
            when="midnight",
            backupCount=settings.log_backup_count,
            encoding="utf-8",
            utc=False,     # 按容器本地时区切分（TZ 已在 compose 里设）
            delay=False,   # 不缓冲，避免进程被杀时丢掉最后的 token 日志
        )
        # maxBytes 构造器不收，只能构造后赋值
        handler.maxBytes = settings.log_max_bytes
        # ⚠️ 刻意不设 extMatch="gz"：压缩路径依赖的 getExtension() 在 3.13 已移除，
        #    设了会在第一次滚动时抛 AttributeError。需要压缩请用外部 logrotate。
        handler.suffix = "%Y-%m-%d"
        setattr(handler, _FILE_HANDLER_MARK, True)
        return handler
    except OSError as exc:
        # 用 print 而非 logger：此刻 logger 还没配好，这条错误本身不能丢
        print(f"[logging] 无法创建日志文件 {path!r}：{exc}", file=sys.stderr, flush=True)
        return None


#: uvicorn 的叶子 logger。必须显式挂 —— 它们默认 propagate=False，不会冒泡到 root。
#: 刻意【不含父 logger "uvicorn"】：冒泡规则会把记录传给所有祖先的 handler，
#: 父子都挂同一个 handler 会让同一行被写多遍（实测 3 遍）。
_UVICORN_LEAF_LOGGERS = ("uvicorn.error", "uvicorn.access")


def setup_logging() -> None:
    """初始化标准日志，输出到 stdout（容器友好）+ 文件（容器重建后可回溯）两处。

    两种输出的 handler 挂在同一批 logger 上：``install_logging_trace()`` 会统一给它们
    挂 ``TraceIdLogFilter`` 并换格式，所以这里**不要**自己设 formatter。

    日志文件不可用时默认**降级为仅控制台 + WARNING**（而非 fail-fast）——
    日志问题不该拖垮真正影响用户的 AI 服务。要与 Java 侧完全一致（写不出即启动失败）
    就把 ``log_file_fail_fast`` 设为 true。
    """
    level = getattr(logging, settings.log_level.upper(), logging.INFO)
    file_handler = _build_file_handler()

    if file_handler is None and settings.log_file_fail_fast:
        raise RuntimeError(
            f"日志文件不可写且 log_file_fail_fast=true：{settings.log_file!r}"
        )

    handlers: list[logging.Handler] = [logging.StreamHandler(sys.stdout)]
    if file_handler is not None:
        handlers.append(file_handler)

    logging.basicConfig(level=level, format=LOG_FORMAT, handlers=handlers, force=True)

    if file_handler is None:
        logging.getLogger(__name__).warning(
            "⚠️ 日志文件不可用，本次仅输出到控制台。"
            "跨服务排障依赖 traceId 串联 Java/Python 两侧日志，"
            "单侧缺失会显著增加排查难度 —— 请检查 %s 的目录权限与挂载。",
            settings.log_file,
        )
    else:
        # 同一实例可被多 logger 复用，无需新建；level 留空以保持各自原有语义。
        for name in _UVICORN_LEAF_LOGGERS:
            lg = logging.getLogger(name)
            lg.addHandler(file_handler)
            lg.propagate = False  # 显式写死，不依赖 uvicorn 各版本的默认值
        logging.getLogger(__name__).info(
            "[logging] 日志文件已就绪：%s（单文件上限 %d 字节，保留 %d 份）",
            settings.log_file,
            settings.log_max_bytes,
            settings.log_backup_count,
        )
