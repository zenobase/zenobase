# Zenobase API

Frontend: [zenobase/zenobase-web](https://github.com/zenobase/zenobase-web). Operations (secrets, rollbacks, migrations, backups): [RUNBOOK.md](RUNBOOK.md).

## Testing

`./mvnw test` runs unit tests only. `./mvnw verify` also runs integration tests (JUnit tag `integration`), which start OpenSearch with Testcontainers and need a running Docker daemon.

## Formatting

After the last Java edit, run `./mvnw spotless:apply` (e.g. `./mvnw spotless:apply test`). CI fails on unformatted code.

## Deployment

Merging to `main` builds the image and pushes it to ECR but doesn't deploy it; deploying to ECS is a manual run of the Deploy workflow. Infra changes in `infra/` are deployed by hand with `./deploy.sh` (`pulumi up` on the `prod` stack). Account-level AWS resources and the Auth0 tenant docs live in [zenobase-infra](https://github.com/zenobase/zenobase-infra), also applied by hand. Never run `./deploy.sh`, `pulumi up` or the Deploy workflow yourself.

## Git

`main` requires signed commits and rejects force pushes. Work on a branch and open a pull request against `main`.
