FROM eclipse-temurin:25.0.5.1_2-jre-alpine-3.24 AS base

RUN addgroup -S app && adduser -S app -G app

COPY target/zenobase.jar /app/zenobase.jar
COPY target/libs/ /app/libs/
COPY docker/java.args /app/java.args
COPY docker/config/logback.xml /etc/app/logback.xml

# The root filesystem is read-only in ECS. Unpack the AWS CRT native library at build time:
# CRT loads it from java.library.path, and only falls back to extracting it into /tmp.
ARG TARGETARCH
RUN case "$TARGETARCH" in arm64) arch=armv8 ;; amd64) arch=x86_64 ;; *) echo "Unsupported arch: $TARGETARCH" >&2; exit 1 ;; esac \
    && if ls /lib/ld-musl-* >/dev/null 2>&1; then libc=musl; else libc=glibc; fi \
    && set -- /app/libs/aws-crt-[0-9]*.jar && [ $# -eq 1 ] \
    && mkdir /app/native \
    && unzip -p "$1" "linux/$arch/$libc/libaws-crt-jni.so" > /app/native/libaws-crt-jni.so \
    && test -s /app/native/libaws-crt-jni.so

WORKDIR /app
USER app

EXPOSE 9000

ENTRYPOINT ["java", "@/app/java.args", "-jar", "/app/zenobase.jar"]

# The cache only works with the exact JVM, JARs and JVM options it was created with, so train on "base" and add it on top.
FROM base

COPY target/app.aot /app/app.aot

ENTRYPOINT ["java", "-XX:AOTCache=/app/app.aot", "@/app/java.args", "-jar", "/app/zenobase.jar"]
