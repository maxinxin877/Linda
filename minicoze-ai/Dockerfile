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
USER minicoze

EXPOSE 8000
# 启动命令固定：uvicorn app.main:app --host 0.0.0.0 --port 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
