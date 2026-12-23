FROM eclipse-temurin:17-jre
RUN mkdir -p /opt/safe/keys && chown -R 10001:10001 /opt/safe
COPY --chown=10001:10001 backend/build/libs/safesphere-api-1.0.0.jar /opt/safe/api.jar
USER 10001:10001
WORKDIR /opt/safe
ENV RELAY_KEY_DIR=/opt/safe/keys BIND_ADDRESS=0.0.0.0
EXPOSE 8080
ENTRYPOINT ["java","-jar","/opt/safe/api.jar"]
