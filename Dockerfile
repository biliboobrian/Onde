# Onde web : une seule image qui sert l'API et le site compilé.
#   docker build -t onde-web .

# --- Site ---
FROM node:22-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

# --- Serveur (sans le SDK Android : le module de l'app n'est pas inclus) ---
FROM eclipse-temurin:21-jdk AS server
WORKDIR /src
ENV ONDE_SERVER_ONLY=1
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
# Le script peut arriver avec des fins de ligne Windows selon la machine qui construit.
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon --version
COPY core core
COPY server server
RUN ./gradlew --no-daemon --no-configuration-cache :server:installDist

# --- Image finale ---
FROM eclipse-temurin:21-jre-alpine
# ffmpeg mesure le niveau sonore des titres (réglage « Volume homogène ») ; tzdata donne l'heure locale au mix de la nuit.
RUN apk add --no-cache ffmpeg tzdata && adduser -D -u 1000 onde && mkdir /data /music && chown onde /data /music
COPY --from=server /src/server/build/install/server /app
COPY --from=web /web/dist /app/web
ENV DATA_DIR=/data STATIC_DIR=/app/web PORT=8000 \
    JAVA_OPTS="-XX:MaxRAMPercentage=60 --enable-native-access=ALL-UNNAMED"
USER onde
VOLUME /data
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s CMD wget -qO /dev/null http://localhost:8000/api/auth/me || exit 1
CMD ["/app/bin/server"]
