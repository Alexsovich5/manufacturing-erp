FROM openjdk:8u131-jre

ADD https://repo1.maven.org/maven2/com/h2database/h2/1.4.195/h2-1.4.195.jar /opt/h2.jar
RUN echo "b99ea1f785c62b2a021664e72de696f8ea896f0da392a1c7baa3d4d47020b126  /opt/h2.jar" | sha256sum -c - \
 && mkdir -p /data

EXPOSE 9092
# H2 1.4.195 creates a database on the first remote connection to it.
CMD ["java", "-cp", "/opt/h2.jar", "org.h2.tools.Server", "-tcp", "-tcpAllowOthers", "-tcpPort", "9092", "-baseDir", "/data"]
