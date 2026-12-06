FROM eclipse-temurin:25.0.5.1_2-jre-alpine-3.24

RUN addgroup -S app && adduser -S app -G app

COPY target/zenobase.jar /app/zenobase.jar
COPY target/libs/ /app/libs/
COPY docker/config/logback.xml /etc/app/logback.xml

WORKDIR /app
USER app

# The root filesystem is read-only in ECS; /tmp stays writable (AWS CRT extracts its native library there).
# Declared as a volume so ECS copies the image's /tmp (mode 1777) into the task's bind mount.
VOLUME ["/tmp"]

ENTRYPOINT ["java", \
    "-Dconfig.file=/etc/app/prod.yaml", \
    "-Duser.timezone=UTC", \
    "-Dlogback.configurationFile=/etc/app/logback.xml", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-jar", "/app/zenobase.jar"]

EXPOSE 9000
