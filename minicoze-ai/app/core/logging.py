"""日志配置：使用标准 logging，不引入 loguru 等第三方日志库。"""

import logging
import sys

from app.core.config import settings

LOG_FORMAT = "%(asctime)s %(levelname)s [%(name)s] %(message)s"


def setup_logging() -> None:
    """按 LOG_LEVEL 初始化标准日志，输出到 stdout（容器友好）。"""
    level = getattr(logging, settings.log_level.upper(), logging.INFO)
    logging.basicConfig(level=level, format=LOG_FORMAT, stream=sys.stdout, force=True)
