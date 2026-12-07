# Zenobase API

Java / Helidon SE backend. Frontend: [zenobase/zenobase-web](https://github.com/zenobase/zenobase-web). See [README.md](README.md) and [RUNBOOK.md](RUNBOOK.md).

## Build and test

- JDK version: `maven.compiler.source` in `pom.xml`. Use the Maven wrapper: `./mvnw`.
- `./mvnw compile` also runs Error Prone static analysis.
- `./mvnw test` runs unit tests. `./mvnw verify` also runs integration tests (JUnit tag `integration`), which start OpenSearch with Testcontainers and need a running Docker daemon.
- CI runs `./mvnw -B spotless:check verify` on pull requests.

## Formatting

After the last Java edit, run `./mvnw spotless:apply`, optionally combined with another goal (e.g. `./mvnw spotless:apply test`). It runs Prettier with `prettier-plugin-java` and needs Node.js on the `PATH`.

## Running and deployment

`./run.sh` builds and starts the backend in local containers, with OpenSearch and localauth0. Merging to `main` builds the image and pushes it to ECR; deploying it to ECS is a manual run of the Deploy workflow. Infra changes in `infra/` (Pulumi, with a mandatory policy pack in `infra/policy/`) are deployed by hand with `./deploy.sh`; never run `./deploy.sh`, `pulumi up` or the Deploy workflow yourself.

## Git

`main` requires signed commits and rejects force pushes. Work on a branch and open a pull request against `main`.
