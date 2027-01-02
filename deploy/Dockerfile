# 部署镜像：先在仓根执行 mvn -B -DskipTests package 产出可执行 jar，
# 再 docker build --platform linux/amd64 -t <image>:<yyyymmdd>-<main sha> .
FROM --platform=linux/amd64 docker.m.daocloud.io/library/eclipse-temurin:17-jre-jammy
LABEL maintainer="zifang"
ENV TZ=Asia/Shanghai
WORKDIR /app
COPY z-mcp-server/target/z-mcp-server-*.jar /app/app.jar
EXPOSE 18095
ENV Z_MCP_PORT=18095
ENV JAVA_OPTS="-Xms256m -Xmx768m"
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD wget -q -O- http://127.0.0.1:18095/mcp/admin/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
