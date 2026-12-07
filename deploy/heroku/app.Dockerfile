FROM maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY course-service course-service
COPY enrollment-service enrollment-service
COPY config-server config-server
COPY portal portal
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21.0.11_10-jre-jammy@sha256:8208b3a3733529f42c4b565bfcbf16d914eb628f3ead8488b6b4d6363fcbe7cf
RUN apt-get update && apt-get install -y --no-install-recommends nginx curl gettext-base tini \
    && ln -sf /dev/stderr /var/log/nginx/error.log \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /workspace/config-server/target/config-server-1.0.0-SNAPSHOT.jar config-server.jar
COPY --from=build /workspace/course-service/target/course-service-1.0.0-SNAPSHOT.jar course-service.jar
COPY --from=build /workspace/enrollment-service/target/enrollment-service-1.0.0-SNAPSHOT.jar enrollment-service.jar
COPY --from=build /workspace/portal/target/portal-1.0.0-SNAPSHOT.jar portal.jar
COPY config-repo config-repo
COPY deploy/heroku/app.sh deploy/heroku/nginx.conf.template deploy/heroku/routes.conf ./
USER 10001
ENTRYPOINT ["/usr/bin/tini", "--", "/bin/bash", "/app/app.sh"]
