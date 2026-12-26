# Stage 1: Build with Maven + Java 21 LTS
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app

COPY pom.xml ./
RUN apk add --no-cache maven && mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -DskipTests package

# Stage 2: Minimal non-root Java 21 runtime
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S tomato && adduser -S tomato -G tomato
COPY --from=build /app/target/*.jar /app/app.jar
RUN chown tomato:tomato /app/app.jar

USER tomato
EXPOSE 8080

# Honor Render/Railway PORT env var while defaulting to 8080
ENTRYPOINT ["sh", "-c", "exec java -XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -Dserver.port=${PORT:-${SERVER_PORT:-8080}} -jar /app/app.jar"]
