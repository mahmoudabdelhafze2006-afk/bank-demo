# ---- build stage -------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
# the backend module lives in backend/ ; database/h2 is copied into the jar by the pom
COPY backend/pom.xml ./backend/pom.xml
RUN mvn -B -q -f backend/pom.xml dependency:go-offline
COPY backend/src ./backend/src
COPY database/h2/bank_system_h2_schema.sql ./database/h2/bank_system_h2_schema.sql
RUN mvn -B -q -f backend/pom.xml -DskipTests package

# ---- runtime stage -----------------------------------------------------------
FROM eclipse-temurin:17-jre
WORKDIR /app

ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8080 \
    DB_PATH=/app/data/bank_system \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"

RUN mkdir -p /app/data
COPY --from=build /build/backend/target/bank-demo-1.0.0.jar /app/bank-demo.jar
# the H2 driver, used by the entrypoint to create the database exactly once
COPY --from=build /root/.m2/repository/com/h2database/h2/ /opt/h2/

# one-time seed script + the seed SQL
COPY docker-entrypoint.sh /app/docker-entrypoint.sh
COPY database/h2/bank_system_h2_seed.sql /app/seed.sql
RUN chmod +x /app/docker-entrypoint.sh

# run as a non-root user
RUN useradd -r -u 10001 appuser && chown -R appuser:appuser /app
USER appuser

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD ["sh", "-c", "wget -qO- http://127.0.0.1:${SERVER_PORT}/actuator/health >/dev/null || exit 1"]

ENTRYPOINT ["/app/docker-entrypoint.sh"]
