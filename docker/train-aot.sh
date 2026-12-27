#!/bin/sh -eu
# Creates the JDK AOT cache (target/app.aot) that the final image in docker/Dockerfile starts from.
# Runs the "base" image against a throwaway OpenSearch, then checks that the final image accepts the cache.
# Needs a packaged JAR (./mvnw package) and a running Docker daemon.
cd "$(dirname "$0")/.."

name="zenobase-aot-$$"
opensearch_image=$(sed -n 's/^ *image: *\(opensearchproject\/opensearch:.*\)$/\1/p' docker-compose.yml)

cleanup() {
    docker rm -f "$name-train" "$name-check" "$name-opensearch" > /dev/null 2>&1 || true
    docker network rm "$name" > /dev/null 2>&1 || true
    docker image rm -f "$name:base" "$name:final" > /dev/null 2>&1 || true
}
trap cleanup EXIT
trap 'exit 1' INT TERM

# wait_for <container> <command>...
wait_for() {
    container=$1
    shift
    for _ in $(seq 120); do
        if docker exec "$container" "$@" > /dev/null 2>&1; then
            return
        fi
        if [ "$(docker inspect -f '{{.State.Running}}' "$container")" != true ]; then
            break
        fi
        sleep 1
    done
    echo "$container did not become ready" >&2
    docker logs --tail 50 "$container" >&2
    exit 1
}

# run_app <container> <docker run arguments>...
run_app() {
    container=$1
    shift
    docker run -d --name "$container" --network "$name" --memory 2g \
        -v "$PWD/conf/application-local.yaml.template:/etc/app/prod.yaml:ro" \
        -e OPENSEARCH_HOST="http://$name-opensearch:9200" \
        -e AUTH0_M2M_CLIENT_ID=training \
        "$@" > /dev/null
    wait_for "$container" wget -q -O /dev/null http://localhost:9000/observe/health/ready
}

docker network create "$name" > /dev/null
docker run -d --name "$name-opensearch" --network "$name" \
    -e discovery.type=single-node \
    -e path.repo=/usr/share/opensearch/data/snapshots \
    -e plugins.security.disabled=true \
    -e DISABLE_INSTALL_DEMO_CONFIG=true \
    -e "OPENSEARCH_JAVA_OPTS=-Xms512m -Xmx512m" \
    "$opensearch_image" > /dev/null
docker buildx build --load --target base -t "$name:base" -f docker/Dockerfile .
wait_for "$name-opensearch" curl -sf http://localhost:9200/_cluster/health

# Serial is what the JVM picks on 1 vCPU, as in production; the cache also works with G1 on larger tasks
run_app "$name-train" --entrypoint java "$name:base" \
    -XX:AOTCacheOutput=/tmp/app.aot -XX:+UseSerialGC @/app/java.args -jar /app/zenobase.jar
# The JVM writes the cache on shutdown
docker stop -t 120 "$name-train" > /dev/null
docker cp "$name-train:/tmp/app.aot" target/app.aot

# By default the JVM ignores a cache it can't use; AOTMode=on makes that an error
docker buildx build --load -t "$name:final" -f docker/Dockerfile .
run_app "$name-check" --read-only -e JAVA_TOOL_OPTIONS=-XX:AOTMode=on "$name:final"
docker logs "$name-check" 2>&1 | grep "Startup took" || true
ls -l target/app.aot
