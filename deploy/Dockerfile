# 后端运行镜像（多阶段）：构建上下文为仓库根目录
#   docker build -f deploy/Dockerfile -t peilian-backend:<tag> .
# 第一阶段用 Maven 3.9 + JDK 17 打包（依赖缓存挂载到 BuildKit cache，重复构建快）；
# 第二阶段仅带 JRE 与非 root 用户运行，体积小、攻击面小。

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY backend/ ./backend/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -DskipTests -f backend/pom.xml package

FROM eclipse-temurin:17-jre-jammy
# 固定 UID/GID，宿主机挂载目录（data/resumes、logs）由 release.sh chown 到 10001
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin app \
    && mkdir -p /app/logs /opt/peilian/data/resumes \
    && chown -R app:app /app /opt/peilian
WORKDIR /app
COPY --from=build /workspace/backend/peilian-bootstrap/target/peilian-bootstrap-*.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
