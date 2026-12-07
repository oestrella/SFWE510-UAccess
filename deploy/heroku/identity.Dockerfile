FROM python:3-alpine AS realm
WORKDIR /realm
COPY identity/realm/uaccess-realm.json source.json
COPY deploy/heroku/hosted_realm.py ./
RUN python hosted_realm.py

FROM quay.io/keycloak/keycloak:26.6.3
ENV KC_DB=postgres
RUN /opt/keycloak/bin/kc.sh build
COPY --from=realm /realm/uaccess-realm.json /opt/keycloak/data/import/uaccess-realm.json
COPY identity/themes/uaccess /opt/keycloak/themes/uaccess
COPY deploy/heroku/identity.sh /opt/keycloak/identity.sh
ENTRYPOINT ["/bin/bash", "/opt/keycloak/identity.sh"]
