# 多阶段构建：前端 → 后端 → 运行镜像。在仓库根目录执行：docker build -f docker/Dockerfile -t vehicle-hub .

FROM node:22-alpine AS web
WORKDIR /src/vehicle-hub-web
COPY vehicle-hub-web/package.json vehicle-hub-web/package-lock.json* ./
RUN npm ci --no-audit --no-fund
COPY vehicle-hub-web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# 协议库还没发布到 Maven Central 时，先在构建上下文里放好 iot-protocols 源码（见 docs/deployment.md）
COPY . .
COPY --from=web /src/vehicle-hub-web/dist ./vehicle-hub-web/dist
RUN --mount=type=cache,target=/root/.m2 \
    if [ -d iot-protocols ]; then mvn -B -q -f iot-protocols/pom.xml install -DskipTests; fi && \
    mvn -B -q install -DskipTests -Pweb

FROM eclipse-temurin:21-jre
RUN groupadd --system vh && useradd --system --gid vh --home /app vh \
    && apt-get update && apt-get install -y --no-install-recommends fonts-noto-cjk curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/vehicle-hub-server/target/vehicle-hub.jar ./vehicle-hub.jar
RUN mkdir -p /app/data /app/config /app/logs && chown -R vh:vh /app
USER vh

# Web / 808 / 主动安全附件 / 1078 / 809 从链路 / 809 上级 / 32960 / HJ 1239
EXPOSE 8086 7808 7809 7810 7812 7813 7814 7815 7816
VOLUME ["/app/data", "/app/logs"]

ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseZGC -XX:+ZGenerational"
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8086/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/vehicle-hub.jar --spring.config.additional-location=optional:file:/app/config/"]
