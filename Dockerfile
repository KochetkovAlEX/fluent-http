FROM maven:3.9.11-eclipse-temurin-11 AS build
WORKDIR /workspace
COPY pom.xml LICENSE ./
COPY src ./src
RUN mvn --batch-mode package -DskipTests && \
    mvn --batch-mode dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=/workspace/dependencies

FROM eclipse-temurin:11-jre
WORKDIR /app
COPY --from=build /workspace/target/http-*.jar /app/
COPY --from=build /workspace/dependencies /app/lib
EXPOSE 8080
CMD ["java", "-cp", "/app/*:/app/lib/*", "net.codestory.http.WebServer"]
