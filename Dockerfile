FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY pom.xml ./
COPY mvnw ./
COPY .mvn/ .mvn/
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src/ src/
# CI runs the tests; the image build only packages the application.
RUN ./mvnw -B clean package -DskipTests

FROM eclipse-temurin:21-jre AS runtime

WORKDIR /app
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home devmind

COPY --from=build /workspace/target/devmind-ai-0.1.0.jar /app/app.jar

USER devmind
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
