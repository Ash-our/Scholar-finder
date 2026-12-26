FROM node:24-bookworm-slim AS web
WORKDIR /web
COPY frontend/package*.json ./
RUN npm ci --ignore-scripts --no-fund --no-audit
COPY frontend/ ./
COPY data/countries.json data/catalogue-manifest.json /data/
COPY scala/src/main/resources/approved-duplicates.json /scala/src/main/resources/
RUN npm run build

FROM eclipse-temurin:21-jdk-jammy AS scala-build
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates && rm -rf /var/lib/apt/lists/*
RUN curl -fsSL https://repo.maven.apache.org/maven2/org/scala-sbt/sbt-launch/1.13.1/sbt-launch-1.13.1.jar -o /tmp/sbt-launch.jar \
    && echo 'b73aabc037a4b6e06b5d07d36edd026a97c3ac11c2f7e0d6f581d8efa47472e8  /tmp/sbt-launch.jar' | sha256sum -c -
COPY build.sbt ./
COPY project/build.properties ./project/
COPY infra/sbt-repositories ./infra/sbt-repositories
COPY infra/jvm.options ./infra/jvm.options
COPY scala/ ./scala/
RUN java -Xmx2g -XX:ActiveProcessorCount=4 -Dsbt.override.build.repos=true -Dsbt.repository.config=/app/infra/sbt-repositories -Dsbt.supershell=false -jar /tmp/sbt-launch.jar stageRuntime

FROM eclipse-temurin:21-jdk-jammy AS api
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends curl ca-certificates libstdc++6 procps && rm -rf /var/lib/apt/lists/*
ENV SM_ROOT=/app SPARK_LOCAL_IP=127.0.0.1
COPY --from=scala-build /app/target/stage/lib/ ./lib/
COPY infra/jvm.options ./infra/jvm.options
COPY scripts/run-scala.sh ./scripts/run-scala.sh
COPY data/ ./data/
COPY --from=web /web/dist ./frontend/dist
RUN chmod +x /app/scripts/run-scala.sh
EXPOSE 8000
ENTRYPOINT ["/app/scripts/run-scala.sh"]
CMD ["serve", "--host", "0.0.0.0", "--port", "8000"]

FROM api AS spark
CMD ["stream"]
