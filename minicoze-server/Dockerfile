# minicoze-server/Dockerfile —— 多阶段：eclipse-temurin:17-jdk 构建 → 17-jre 运行
FROM eclipse-temurin:17-jdk AS build
WORKDIR /build

# 宿主无 Maven 也能构建：使用工程自带的 mvnw（Linux 下 ./mvnw）
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q -DskipTests dependency:go-offline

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

USER minicoze
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
