# SpamGuard web app: Java server + Weka model
FROM eclipse-temurin:17-jdk

WORKDIR /app
COPY weka.jar spam_smo.model ./
COPY web-app/ ./web-app/

WORKDIR /app/web-app
RUN javac -encoding UTF-8 -cp ../weka.jar SpamServer.java

ENV JAVA_TOOL_OPTIONS="-Xmx300m -Djava.awt.headless=true"
EXPOSE 8080
CMD ["java", "-cp", "../weka.jar:.", "SpamServer"]
