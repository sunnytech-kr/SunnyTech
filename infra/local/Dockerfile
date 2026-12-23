FROM python:3.12-slim AS ai
WORKDIR /app
COPY ai/requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt
COPY ai/*.py ./ai/
USER 10001
CMD ["python", "-m", "uvicorn", "ai.main:app", "--host", "0.0.0.0", "--port", "8000"]

FROM eclipse-temurin:17-jdk-jammy AS java-build
WORKDIR /app
COPY backend/ ./
RUN sh gradlew --no-daemon :api:bootJar :batch:bootJar \
    && cp api/build/libs/*.jar /app/api.jar \
    && cp batch/build/libs/*.jar /app/batch.jar

FROM eclipse-temurin:17-jre-jammy AS batch
COPY --from=java-build /app/batch.jar /app/batch.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/batch.jar"]

FROM eclipse-temurin:17-jre-jammy AS api
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
COPY --from=java-build /app/api.jar /app/api.jar
USER 10001
ENTRYPOINT ["java", "-jar", "/app/api.jar"]

FROM node:22-alpine AS web-build
WORKDIR /app
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
ARG VITE_PASSKEYS_ENABLED=false
RUN npm run build

FROM nginx:stable-alpine AS web
COPY infra/local/default.conf /etc/nginx/conf.d/default.conf
COPY --from=web-build /app/dist/ /usr/share/nginx/html/
