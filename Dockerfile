# One container: Spring Boot serves both the API and the built React app.

# 1. build React
FROM node:24-slim AS web
WORKDIR /web
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# 2. build the Spring jar, with React inside it
FROM maven:3.9-eclipse-temurin-21 AS api
WORKDIR /api
COPY backend/pom.xml ./
COPY backend/src ./src
COPY --from=web /web/dist ./src/main/resources/static
RUN mvn -B -Dmaven.test.skip=true package

# 3. run it, as a normal user
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=api /api/target/clientflow-api-0.1.0.jar app.jar
USER 10001
ENV BIND_ADDRESS=0.0.0.0
# Sized for a free 512 MB server
CMD ["java", "-Xmx220m", "-Xss512k", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-jar", "app.jar"]
