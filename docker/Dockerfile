FROM eclipse-temurin:25.0.5.1_2-jre-alpine-3.24

RUN addgroup -S app && adduser -S app -G app

COPY target/zenobase.jar /app/zenobase.jar
COPY target/libs/ /app/libs/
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

# guice_custom_class_loading=CHILD keeps Guice from using deprecated sun.misc.Unsafe methods
ENTRYPOINT ["java", \
    "-Dconfig.file=/etc/app/prod.yaml", \
    "-Duser.timezone=UTC", \
    "-Dlogback.configurationFile=/etc/app/logback.xml", \
    "-Dguice_custom_class_loading=CHILD", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:-UsePerfData", \
    "-XX:+ErrorFileToStderr", \
    "-Djava.library.path=/app/native", \
    "-jar", "/app/zenobase.jar"]

EXPOSE 9000
