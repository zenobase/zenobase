# Infrastructure

The Pulumi program in this directory manages the following AWS resources:

- Elastic Container Service (ECS), runs the application's Docker image as Fargate tasks
- Elastic Container Registry, (ECR), stores the application's Docker image
- Application Load Balancer (ALB), routes requests to ECS
- Amazon OpenSearch Service, stores application data
- Secrets Manager, stores API keys
- Web Application Firewall (WAF), protects access to the ALB
- CloudWatch Logs, collects logs from ECS and OpenSearch
- CloudWatch alarms, email `alarmEmail` about ALB and OpenSearch problems
- Amazon Simple Email Service, sends transactional emails
- S3 buckets for storing ALB logs and OpenSearch snapshots
- (Transient) EC2 bastion instances, used for troubleshooting

Account-level resources shared with the frontend (IAM users and OIDC provider, Route 53 zone, ACM certificate, SES identities, CloudTrail, AWS Config, GuardDuty) are managed in [zenobase-infra](https://github.com/zenobase/zenobase-infra), which also documents the [Auth0 tenant](https://github.com/zenobase/zenobase-infra/tree/main/auth0).

## Prerequisites

- AWS account with CLI configured
- [Session Manager plugin](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager-working-with-install-plugin.html) (for bastion access):
    ```sh
    curl "https://s3.amazonaws.com/session-manager-downloads/plugin/latest/mac_arm64/session-manager-plugin.pkg" -o "session-manager-plugin.pkg"
    sudo installer -pkg session-manager-plugin.pkg -target /
    sudo ln -s /usr/local/sessionmanagerplugin/bin/session-manager-plugin /usr/local/bin/session-manager-plugin
    rm session-manager-plugin.pkg
    ```
- Pulumi (`brew install pulumi`) with a Pulumi Cloud account
- Node.js (see `../.nvmrc`) and pnpm (`npm install -g pnpm`; the version is pinned in `package.json`)

## AWS: Account-level prerequisites

The GitHub OIDC identity provider and the ACM certificate for `zenobase.com` / `*.zenobase.com` are managed in [zenobase-infra](https://github.com/zenobase/zenobase-infra). Get the certificate ARN for Pulumi config from there:

```sh
pulumi stack output certificateArn --stack ejain-zeno/zenobase-infra/prod
```

## Pulumi: Initial Setup

```sh
cd infra
pnpm install
pulumi stack init prod
```

Set the certificate ARN (written to `Pulumi.prod.yaml`):

```sh
pulumi config set certificateArn <arn>
```

Other config values are in `Pulumi.prod.yaml`.

## AWS: Secrets Manager

Store the production secrets file (API keys, credentials — not ES config, which is in `Pulumi.prod.yaml`):

```sh
aws secretsmanager create-secret \
  --name zenobase/prod/zenobase-api-config \
  --secret-string file://./prod.yaml \
  --region us-east-1
```

ECS injects this secret as the `APPLICATION_CONF` environment variable, which the app reads as YAML config.

## Bootstrap

1. Run `../deploy.sh` locally to create all infrastructure (including the GitHub Actions IAM roles).
2. Configure the GitHub Actions role ARNs (the Deploy and Build workflows use separate roles):
    ```sh
    gh variable set AWS_ROLE_ARN --body "$(pulumi stack output ghActionsRoleArn)"
    gh variable set AWS_BUILD_ROLE_ARN --body "$(pulumi stack output ghActionsBuildRoleArn)"
    ```
3. Create the `prod` GitHub environment, limited to `main`. The deploy role only trusts jobs running in it; the build role trusts jobs on `main` that have no environment.
    ```sh
    gh api -X PUT repos/zenobase/zenobase/environments/prod --input - <<< '{"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}'
    gh api -X POST repos/zenobase/zenobase/environments/prod/deployment-branch-policies -f name=main -f type=branch
    ```
4. Create a DNS ALIAS record pointing `zenobase.com` to the ALB DNS name (`pulumi stack output albDnsName`).
5. On the first run the service will be unhealthy because there are no images in ECR yet.
6. Push to `main` to trigger the CI workflow (tests, builds, and pushes images to ECR).
7. Deploy using the procedure in [RUNBOOK.md](../RUNBOOK.md).
