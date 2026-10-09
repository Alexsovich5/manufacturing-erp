COMPOSE ?= docker compose
MVN_ARGS ?=
ERP = $(COMPOSE) run --rm app java -jar target/manufacturing-erp.jar
PLANT ?= 1000
FROM ?= 2017-03-01
TO ?= 2017-03-31

.PHONY: test compose-config build jar shell clean smoke demo down

test: compose-config
	$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) verify

# Rendered compose configuration, checked by ComposePortsTest.
compose-config:
	mkdir -p target
	$(COMPOSE) config > target/compose.rendered.yml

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

demo: jar
	$(ERP) init-db --reset
	$(ERP) seed
	$(ERP) import-sap --plant $(PLANT) --from $(FROM) --to $(TO)
	$(ERP) schedule --from $(FROM) --to $(TO)
	$(ERP) quality record --order 000001000102 --type VISUAL --result PASS --inspector QC-01
	$(ERP) report --plant $(PLANT) --from $(FROM) --to $(TO)
	$(ERP) kpi --from $(FROM) --to $(TO)

down:
	$(COMPOSE) down
