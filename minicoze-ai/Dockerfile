# minicoze-ai/Dockerfile —— python:3.12-slim + 非 root 用户
FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

WORKDIR /app

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY app/ app/

# 非 root 运行
RUN useradd -r -u 10002 minicoze && chown -R minicoze:minicoze /app

# 🔴 日志目录必须【在切到非 root 之前】建好并授权。
#   RotatingFileHandler 不会自动建父目录，若目录不存在或属主是 root，
#   非 root 用户会 PermissionError → 降级为仅控制台（见 core/logging.py）。
#   这里显式创建，compose 侧再用 named volume 覆盖，容器重建后历史日志仍在。
RUN mkdir -p /app/logs && chown -R minicoze:minicoze /app/logs

USER minicoze

EXPOSE 8000
# 启动命令固定：uvicorn app.main:app --host 0.0.0.0 --port 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
