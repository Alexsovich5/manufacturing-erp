FROM openjdk:8u131-jdk

ADD https://archive.apache.org/dist/maven/maven-3/3.5.0/binaries/apache-maven-3.5.0-bin.tar.gz /tmp/maven.tgz
RUN echo "878b8b93a8f9685aefba5c21a17b46eb141b1122  /tmp/maven.tgz" | sha1sum -c - \
 && tar -xzf /tmp/maven.tgz -C /opt \
 && ln -s /opt/apache-maven-3.5.0 /opt/maven \
 && rm /tmp/maven.tgz

ENV MAVEN_HOME=/opt/maven PATH=/opt/maven/bin:$PATH
WORKDIR /src
