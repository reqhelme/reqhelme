# ReqHelme examples

Two ordinary Spring Boot 4 applications that use ReqHelme the way any consumer would. Neither is
published. Nothing here is a dependency of the library.

| Application | Port | Role |
|---|---|---|
| `downstream-test-service` | 8081 (+ 8082 raw fault socket) | Deterministic downstream APIs: CRUD, faults, auth, cache, 202 operations, streaming. Does not use ReqHelme. |
| `reqhelme-demo-service` | 8080 | Consumes ReqHelme through `reqhelme-spring-boot-starter` and `reqhelme-dashboard`, with one endpoint per feature. |
| `end-to-end-tests` | random | Starts both apps and checks the scenario catalog over HTTP. |

## Prerequisites

- JDK 25.
- The library installed in your local Maven repository, from the repository root:

  ```bash
  ./mvnw install -DskipTests
  ```

The examples resolve `io.github.reqhelme:*:0.1.0-SNAPSHOT` from `~/.m2`, never from the library
sources.

## Run

From IntelliJ, open the `examples` folder as a project (or import `examples/pom.xml`) and use the
shared run configurations:

- **ReqHelme Demo | Downstream Service**
- **ReqHelme Demo | Consumer Service**
- **ReqHelme Demo | Start All** (both)
- **ReqHelme Demo | End-to-End Tests**

From a terminal:

```bash
cd examples
../mvnw -pl downstream-test-service spring-boot:run      # terminal 1
../mvnw -pl reqhelme-demo-service spring-boot:run        # terminal 2
```

Configuration lives in `downstream.yml` and `demo.yml` (each app sets `spring.config.name`, so both
can share one classpath in the end-to-end tests).

## Try it

- Requests: open any file in `requests/`, choose the `local` environment, and run. Each request says
  what to expect; many have assertions.
- Dashboard: <http://localhost:8080/reqhelme>. It has no authentication. In real deployments,
  restrict access at the network level.
- Downstream counters: `GET http://localhost:8081/scenario/counters`. Reset with `POST /scenario/reset`.
- Logs: the demo logs one compact line per request (`reqhelme.defaults.logging`).

The full list with expected outcomes is in [SCENARIOS.md](SCENARIOS.md).

## Automated end-to-end tests

```bash
cd examples
../mvnw verify
```

`end-to-end-tests` starts both applications on free ports, resets the downstream state before each
scenario, and checks the demo's answers together with the downstream call counts.

## Load tests

The [k6](https://k6.io) scripts are in `load/`. Start both apps first.

```bash
k6 run load/steady.js                       # normal traffic
k6 run -e SCENARIO=dedup load/steady.js     # identical concurrent GETs
k6 run load/failure-storm.js                # failures, retries and the circuit breaker under load
```

Compare runs with the dashboard enabled and disabled (`reqhelme.dashboard.enabled=false`) and with
logging on and off. Record the machine, JDK and settings next to the numbers. No results are
committed until they have been measured.

## Optional infrastructure

`docker-compose.yml` starts Redis for the Spring Cache adapter demo (`reqhelme.cache.spring-cache`).
Nothing else needs Docker.

## HTTPS

`tls/generate-certs.sh` creates a local CA, a server certificate and a client certificate with
`keytool` under `tls/out/` (git-ignored). The script prints the properties for running the downstream
service on HTTPS (8443) and the matching `reqhelme.clients.*.ssl` settings. Insecure options
(`verify-certificates: false`) are for that demonstration only.

## Troubleshooting

- `Could not resolve io.github.reqhelme...`: run `./mvnw install -DskipTests` in the repository root.
- Port already in use: the apps need 8080, 8081 and 8082. Override with `--server.port` /
  `--downstream.fault-port`, and update `external.downstream.*` in `demo.yml`.
- A scenario shows unexpected counts: reset the downstream state first.
