COMPOSE ?= docker compose
MVN_ARGS ?=

.PHONY: test build jar shell clean smoke

test:
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) verify

build:
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) -DskipTests package

jar:
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) -DskipTests package

shell:
	$(COMPOSE) run --rm app bash

clean:
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) clean

smoke:
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) org.apache.maven.plugins:maven-dependency-plugin:3.0.1:get -Dartifact=com.h2database:h2:1.4.195
