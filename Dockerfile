FROM maven:3.9.9-eclipse-temurin-17 AS build
ARG MODULE
WORKDIR /workspace
COPY pom.xml .
COPY backend/pom.xml backend/
COPY gateway/pom.xml gateway/
COPY course-service/pom.xml course-service/
COPY backend/src backend/src
COPY gateway/src gateway/src
COPY course-service/src course-service/src
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked mvn -B -pl "${MODULE}" -am -DskipTests package && cp "${MODULE}"/target/*.jar /studystep.jar

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /studystep.jar app.jar
ENTRYPOINT ["java","-jar","app.jar"]
