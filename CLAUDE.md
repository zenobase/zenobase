# Zenobase API

Java 25 / Helidon SE backend. Frontend: [zenobase/zenobase-web](https://github.com/zenobase/zenobase-web). See [README.md](README.md) and [RUNBOOK.md](RUNBOOK.md).

## Build and test

- Java 25 (Temurin in CI). Use the Maven wrapper: `./mvnw`.
- `./mvnw compile` also runs Error Prone static analysis.
- `./mvnw test` runs unit tests. `./mvnw verify` also runs integration tests (JUnit tag `integration`), which start OpenSearch with Testcontainers and need a running Docker daemon.
- CI runs `./mvnw -B spotless:check verify` on pull requests.

## Formatting

After the last Java edit, run `./mvnw spotless:apply`, optionally combined with another goal (e.g. `./mvnw spotless:apply test`). It runs Prettier with `prettier-plugin-java` and needs Node.js on the `PATH`.

## Infrastructure

Pulumi (TypeScript) lives in `infra/`, with a mandatory compliance policy pack in `infra/policy/`. Infra changes are deployed by hand with `./deploy.sh`; never run it, `pulumi up` or the Deploy workflow yourself.

## Git

`main` requires signed commits and rejects force pushes. Work on a branch and open a pull request against `main`.
