FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY backend/pom.xml ./pom.xml
COPY backend/src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/target/prep-0.1.0.jar ./mindloop.jar
RUN mkdir data
EXPOSE 8080
ENTRYPOINT ["java","-jar","mindloop.jar"]
