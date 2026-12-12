FROM eclipse-temurin:21-jdk
WORKDIR /app
COPY target/kawan.jar app.jar
ENV DB_PASSWORD=secret123
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
