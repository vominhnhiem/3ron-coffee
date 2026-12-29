FROM eclipse-temurin:25-jdk
WORKDIR /app
COPY ["Source Packages/BE", "src"]
COPY ["lib", "lib"]
RUN mkdir -p /app/out && \
    find src -name "*.java" ! -path "*/ui/*" ! -path "*/fx/*" > sources.txt && \
    javac -encoding UTF-8 -cp "lib/*" -d /app/out @sources.txt
ENV PORT=10000
EXPOSE 10000
CMD ["java", "-cp", "/app/out:/app/lib/*", "coffeeshift.be.net.CloudServerMain"]
