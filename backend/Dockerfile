# The result is the same for every kind of computer, so it is built on this one.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
# The first line gets Maven itself. It tries more than once, as one hiccup of the line would stop the whole build.
RUN --mount=type=cache,target=/root/.m2 for wait in 5 15 30; do ./mvnw -q -v > /dev/null && break; sleep $wait; done; \
    ./mvnw -q -B -pl app -am package -DskipTests

FROM eclipse-temurin:25-jre
# curl is only for the health check in compose.yaml.
# Tesseract reads the words in scans. English is always there. More languages: TEXT_LANGUAGES="deu fra ben" in .env.
ARG TEXT_LANGUAGES=""
# The upgrade brings fixes of known holes that came after the picture this builds on. Pebble, which starts services there, is not used here.
RUN apt-get update && apt-get upgrade -y && apt-get install -y --no-install-recommends curl tesseract-ocr $(for l in $TEXT_LANGUAGES; do echo "tesseract-ocr-$l"; done) && rm -rf /var/lib/apt/lists/* /usr/bin/pebble
RUN useradd --system --uid 10001 modulyard
WORKDIR /app
COPY --from=build /src/app/target/modulyard.jar modulyard.jar
USER modulyard
# Smaller objects: the same work in less memory.
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "-jar", "modulyard.jar"]
