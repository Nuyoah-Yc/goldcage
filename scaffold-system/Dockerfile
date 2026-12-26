# syntax=docker/dockerfile:1
# JDK 版本与 pom.xml 的 java.version（Kotlin jvmTarget）保持一致
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /workspace
COPY . .
# 可选的 Maven 中央仓库镜像地址；留空使用官方源。
ARG MAVEN_MIRROR_URL=
RUN --mount=type=cache,target=/root/.m2/repository <<'EOF'
set -eu
mirrors=""
proxies=""
if [ -n "${MAVEN_MIRROR_URL:-}" ]; then
  mirrors="<mirrors><mirror><id>build-mirror</id><mirrorOf>central</mirrorOf><url>${MAVEN_MIRROR_URL}</url></mirror></mirrors>"
fi
# Maven 不读取 HTTPS_PROXY 环境变量，构建代理需写入 settings.xml。
proxy="${HTTPS_PROXY:-}"
if [ -n "$proxy" ]; then
  proxy="${proxy#*://}"
  proxy="${proxy%/}"
  proxies="<proxies><proxy><id>build-proxy</id><active>true</active><protocol>http</protocol><host>${proxy%:*}</host><port>${proxy##*:}</port></proxy></proxies>"
fi
printf '<settings>%s%s</settings>' "$mirrors" "$proxies" > /tmp/maven-settings.xml
mvn -B -ntp -s /tmp/maven-settings.xml -pl scaffold-admin -am package -DskipTests
EOF

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /workspace/scaffold-admin/target/scaffold-admin-*.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
