# Stage 1: Build the JAR using Maven
FROM maven:3.9.16-eclipse-temurin-17 AS builder

LABEL org.opencontainers.image.description="Birthday Calendar Service creates and synchronizes a birthday calendar from CardDAV address book data."

WORKDIR /build

# Copy pom.xml and download dependencies first (for Docker cache)
COPY pom.xml .
RUN mvn -B dependency:go-offline

# Copy the full source tree and build the application
COPY src ./src
RUN mvn -B clean package -DskipTests

# Stage 2: Minimal runtime image
FROM eclipse-temurin:22-jre-jammy

WORKDIR /app

# Optional: add tini to manage signals properly
RUN apt-get update && apt-get install -y --no-install-recommends tini && rm -rf /var/lib/apt/lists/*

# Create a non-root user
RUN useradd -r -s /usr/sbin/nologin bcsuser
USER bcsuser

# Copy the built jar from the builder stage
COPY --from=builder /build/target/*.jar /app/bcs.jar

# Optionally copy default config
# COPY bcs.yml .
# COPY logback.xml .

ENTRYPOINT ["/usr/bin/tini", "--"]
CMD ["java", "-jar", "bcs.jar"]
