# 职责：定义后端构建与运行镜像，按文件中的阶段准备依赖、编译应用并启动 Java 服务。
# 运行配置：数据库、认证、邮件及模型连接由容器启动时的环境变量提供。
# 文件说明：后端容器构建配置，定义 Java 服务的构建、运行环境及启动入口。
ARG MAVEN_IMAGE=maven:3.9-eclipse-temurin-17
ARG JAVA_IMAGE=eclipse-temurin:17-jre-jammy
FROM ${MAVEN_IMAGE} AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
COPY deploy/maven-settings.xml /tmp/maven-settings.xml
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -s /tmp/maven-settings.xml -Dmaven.test.skip=true package

FROM ${JAVA_IMAGE}
RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked \
    rm -f /etc/apt/apt.conf.d/docker-clean \
    && sed -i 's|http://archive.ubuntu.com|https://archive.ubuntu.com|g; s|http://security.ubuntu.com|https://security.ubuntu.com|g' /etc/apt/sources.list \
    && apt-get -o Acquire::Retries=5 update \
    && apt-get -o Acquire::Retries=5 install -y --no-install-recommends ffmpeg curl \
    && groupadd --gid 10001 app && useradd --uid 10001 --gid app app \
    && mkdir -p /app/private-files && chown -R app:app /app
WORKDIR /app
COPY --from=build /build/target/kaoyan-ai-server-0.0.1-SNAPSHOT.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]
