#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ -f .env ]]; then set -a; source .env; set +a; fi
if [[ -f backend/target/api-automated-0.1.0.jar ]]; then
 mkdir -p .runtime
 JAR_HASH="$(shasum -a 256 backend/target/api-automated-0.1.0.jar | cut -d ' ' -f 1)"
 RUNTIME_JAR=".runtime/api-$JAR_HASH.jar"
 if [[ ! -f "$RUNTIME_JAR" ]]; then cp backend/target/api-automated-0.1.0.jar "$RUNTIME_JAR"; fi
 exec java -jar "$RUNTIME_JAR" "$@"
fi
exec ./mvnw -f backend/pom.xml spring-boot:run "$@"
