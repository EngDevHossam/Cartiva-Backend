FROM eclipse-temurin:17-jdk AS compile
WORKDIR /src
COPY gradle gradle
COPY gradlew settings.gradle build.gradle gradle.properties ./
COPY src src
RUN sh gradlew --no-daemon clean build installDist
FROM eclipse-temurin:17-jre
WORKDIR /srv
COPY --from=compile /src/build/install/CartivaServer ./
USER 10001
EXPOSE 8090
ENTRYPOINT ["/srv/bin/CartivaServer"]
