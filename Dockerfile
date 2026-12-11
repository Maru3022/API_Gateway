# syntax=docker/dockerfile:1.7
FROM eclipse-temurin:21-jre-alpine
RUN apk upgrade --no-cache

WORKDIR /app

RUN addgroup -S -g 10001 spring && adduser -S -D -H -u 10001 -G spring spring
ARG JAR_FILE=target/API_Gateway-0.0.1-SNAPSHOT.jar
COPY --chown=10001:10001 ${JAR_FILE} app.jar
USER 10001:10001

EXPOSE 8075

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]