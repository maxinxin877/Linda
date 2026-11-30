# minicoze-server/Dockerfile —— 多阶段：eclipse-temurin:17-jdk 构建 → 17-jre 运行
FROM eclipse-temurin:17-jdk AS build
WORKDIR /build

# 宿主无 Maven 也能构建：使用工程自带的 mvnw（Linux 下 ./mvnw）
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q -DskipTests org.apache.maven.plugins:maven-dependency-plugin:3.8.1:go-offline

COPY src/ src/
RUN ./mvnw -B -q -DskipTests package

FROM eclipse-temurin:17-jre AS runtime

# curl 供容器 healthcheck（curl http://127.0.0.1:8080/api/health）使用；非 root 运行
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -r -u 10001 minicoze

WORKDIR /app
COPY --from=build /build/target/*.jar /app/app.jar

# 🔴 日志目录必须【在 USER 之前】建好并授权。
#   logback 的 RollingFileAppender 不会自动建父目录；
#   目录不存在或属主是 root 时，非 root 用户写不进去。
#   compose 侧再用 named volume 覆盖 /app/logs，容器重建后历史日志仍在宿主机。
RUN mkdir -p /app/logs && chown -R minicoze:minicoze /app/logs

USER minicoze
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
