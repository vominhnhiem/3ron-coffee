# Dockerfile deploy Backend Java WebSocket + Cổng Web Nhân viên lên Render.com (miễn phí 24/7)
FROM eclipse-temurin:25-jdk-alpine AS builder
WORKDIR /app

COPY ["Source Packages", "Source Packages"]
COPY lib lib

# Biên dịch phần BE (không cần JavaFX trên server Linux) và đóng gói kèm web/index.html
RUN mkdir -p /app/out && \
    find "Source Packages/BE" -name "*.java" > sources.txt && \
    javac -encoding UTF-8 -cp "lib/*" -d /app/out @sources.txt && \
    mkdir -p /app/out/coffeeshift/fe/web && \
    cp "Source Packages/FE/coffeeshift/fe/web/index.html" /app/out/coffeeshift/fe/web/

FROM eclipse-temurin:25-jre-alpine
RUN apk add --no-cache nginx
WORKDIR /app

COPY --from=builder /app/out /app/classes
COPY lib/*.jar /app/lib/
COPY docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod +x /app/docker-entrypoint.sh

EXPOSE 10000
ENTRYPOINT ["/app/docker-entrypoint.sh"]
