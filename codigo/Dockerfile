FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -q -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache curl && addgroup -S bank && adduser -S bank -G bank && mkdir /dados && chown bank:bank /dados
WORKDIR /app
COPY --from=build /workspace/target/iceibank-0.0.1-SNAPSHOT.jar /app/iceibank.jar
USER bank
ENV EVENT_DIRECTORY=/dados
VOLUME /dados
ENTRYPOINT ["java","-jar","/app/iceibank.jar"]
