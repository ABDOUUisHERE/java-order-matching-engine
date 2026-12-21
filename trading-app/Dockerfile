FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY matching-core/pom.xml matching-core/
COPY matching-runtime/pom.xml matching-runtime/
COPY trading-app/pom.xml trading-app/
COPY benchmarks/pom.xml benchmarks/
RUN ./mvnw -B dependency:go-offline -pl trading-app -am
COPY matching-core/ matching-core/
COPY matching-runtime/ matching-runtime/
COPY trading-app/ trading-app/
RUN ./mvnw -B package -pl trading-app -am -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/trading-app/target/*.jar app.jar
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=3 \
    CMD wget -qO- http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "app.jar"]
