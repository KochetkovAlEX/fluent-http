FROM maven:3.9.11-eclipse-temurin-11 AS build
WORKDIR /workspace
COPY pom.xml LICENSE ./
COPY src ./src
RUN find src -type f \( -name '*.java' -o -name '*.html' -o -name '*.txt' -o -name '*.less' -o -name '*.litcoffee' -o -name '*.js' -o -name '*.md' -o -name '*.yml' -o -name '*.json' \) -exec sed -i 's/\r$//' {} +
RUN --mount=type=cache,target=/root/.m2 mvn --batch-mode package -DskipTests && \
    mvn --batch-mode dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=/workspace/dependencies
COPY examples/cache-demo ./examples/cache-demo
RUN mkdir -p /workspace/demo-classes && \
    javac --release 11 -cp '/workspace/target/*:/workspace/dependencies/*' -d /workspace/demo-classes $(find examples/cache-demo -name '*.java')

FROM build AS tests
CMD ["mvn", "--batch-mode", "test"]

FROM eclipse-temurin:11-jre AS runtime
WORKDIR /app
COPY --from=build /workspace/target/http-*.jar /app/
COPY --from=build /workspace/dependencies /app/lib
EXPOSE 8080

FROM runtime AS demo
COPY --from=build /workspace/demo-classes /app/demo
CMD ["java", "-cp", "/app/demo:/app/*:/app/lib/*", "net.codestory.http.cache.demo.CacheDemo"]

FROM runtime AS standalone
CMD ["java", "-cp", "/app/*:/app/lib/*", "net.codestory.http.WebServer"]
