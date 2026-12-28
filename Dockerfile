FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sh mvnw -q -B -ntp dependency:go-offline
COPY src src
RUN sh mvnw -q -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system finscope
USER finscope
COPY --from=build /app/target/finscope.jar /finscope.jar
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "/finscope.jar"]
