import * as pulumi from "@pulumi/pulumi";
import * as aws from "@pulumi/aws";

const config = new pulumi.Config("zenobase");
const awsConfig = new pulumi.Config("aws");
const region = awsConfig.require("region");
const accountId = aws.getCallerIdentity().then(id => id.accountId);
const certificateArn = config.require("certificateArn");
const imageTag = config.require("imageTag");
const opensearchSnapshotBucket = config.get("opensearchSnapshotBucket") || "";
const opensearchDomain = config.get("opensearchDomain") || "zenobase";
const opensearchReplayDomain = config.get("opensearchReplayDomain") || "";
const opensearchRebuildDomain = config.get("opensearchRebuildDomain") || "";
const opensearchVersion = config.get("opensearchVersion") || "OpenSearch_3.3";
const webHostname = config.get("webHostname") || "http://localhost:5173";
const apiHostname = config.get("apiHostname") || "http://localhost:9000";
const sentryDsn = config.get("sentryDsn") || "";
const sentryTracesSampleRate = config.get("sentryTracesSampleRate") || "1.0";
const bastionEnabled = config.get("bastionEnabled") === "true";
const fargateCpu = config.get("fargateCpu") || "1024";
const fargateMemory = config.get("fargateMemory") || "2048";
const opensearchInstanceType = config.get("opensearchInstanceType") || "t3.medium.search";
const alarmEmail = config.get("alarmEmail");

// ---------- GitHub Actions IAM Role ----------

const ghOidcArn = pulumi.all([accountId]).apply(([account]) =>
    `arn:aws:iam::${account}:oidc-provider/token.actions.githubusercontent.com`);

const ghActionsTrust = (subject: string) => ghOidcArn.apply(oidcArn => JSON.stringify({
    Version: "2012-10-17",
    Statement: [{
        Effect: "Allow",
        Principal: { Federated: oidcArn },
        Action: "sts:AssumeRoleWithWebIdentity",
        Condition: {
            StringEquals: {
                "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
                "token.actions.githubusercontent.com:sub": `repo:zenobase/zenobase:${subject}`,
            },
        },
    }],
}));

// Deploy workflow: jobs in the prod environment, which only allows main.
const ghActionsRole = new aws.iam.Role("zenobase-github-actions", {
    name: "GitHubActionsZenobase",
    assumeRolePolicy: ghActionsTrust("environment:prod"),
    tags: { Name: "zenobase-github-actions" },
});

// Build workflow: jobs on main without an environment (a job's environment replaces the ref in the subject).
const ghActionsBuildRole = new aws.iam.Role("zenobase-github-actions-build", {
    name: "GitHubActionsZenobaseBuild",
    assumeRolePolicy: ghActionsTrust("ref:refs/heads/main"),
    tags: { Name: "zenobase-github-actions-build" },
});

// ---------- VPC ----------

const vpc = new aws.ec2.Vpc("zenobase-vpc", {
    cidrBlock: "10.0.0.0/16",
    enableDnsSupport: true,
    enableDnsHostnames: true,
    tags: { Name: "zenobase" },
});

const flowLogGroup = new aws.cloudwatch.LogGroup("zenobase-vpc-flow-logs", {
    name: "/zenobase/vpc-flow-logs",
    retentionInDays: 14,
});

const flowLogRole = new aws.iam.Role("zenobase-vpc-flow-logs-role", {
    assumeRolePolicy: pulumi.all([accountId]).apply(([account]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Action: "sts:AssumeRole",
            Effect: "Allow",
            Principal: { Service: "vpc-flow-logs.amazonaws.com" },
            Condition: {
                StringEquals: { "aws:SourceAccount": account },
                ArnLike: { "aws:SourceArn": `arn:aws:ec2:${region}:${account}:vpc-flow-log/*` },
            },
        }],
    })),
    tags: { Name: "zenobase-vpc-flow-logs" },
});

new aws.iam.RolePolicy("zenobase-vpc-flow-logs-policy", {
    role: flowLogRole.id,
    policy: flowLogGroup.arn.apply(groupArn => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Action: ["logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogGroups", "logs:DescribeLogStreams"],
            Resource: [groupArn, `${groupArn}:*`],
        }],
    })),
});

new aws.ec2.FlowLog("zenobase-vpc-flow-log", {
    vpcId: vpc.id,
    trafficType: "REJECT", // ALB access logs already cover accepted inbound traffic
    logDestination: flowLogGroup.arn,
    iamRoleArn: flowLogRole.arn,
    tags: { Name: "zenobase" },
});

const igw = new aws.ec2.InternetGateway("zenobase-igw", {
    vpcId: vpc.id,
    tags: { Name: "zenobase" },
});

const publicRouteTable = new aws.ec2.RouteTable("zenobase-rt", {
    vpcId: vpc.id,
    routes: [{ cidrBlock: "0.0.0.0/0", gatewayId: igw.id }],
    tags: { Name: "zenobase-public" },
});

const subnetA = new aws.ec2.Subnet("zenobase-subnet-a", {
    vpcId: vpc.id,
    cidrBlock: "10.0.1.0/24",
    availabilityZone: `${region}a`,
    tags: { Name: "zenobase-a" },
});

const subnetB = new aws.ec2.Subnet("zenobase-subnet-b", {
    vpcId: vpc.id,
    cidrBlock: "10.0.2.0/24",
    availabilityZone: `${region}b`,
    tags: { Name: "zenobase-b" },
});

new aws.ec2.RouteTableAssociation("zenobase-rta-a", {
    subnetId: subnetA.id,
    routeTableId: publicRouteTable.id,
});

new aws.ec2.RouteTableAssociation("zenobase-rta-b", {
    subnetId: subnetB.id,
    routeTableId: publicRouteTable.id,
});

// Security groups do the filtering; the NACL only blocks SSH and RDP.
new aws.ec2.DefaultNetworkAcl("zenobase-default-acl", {
    defaultNetworkAclId: vpc.defaultNetworkAclId,
    ingress: [
        { ruleNo: 100, action: "deny", protocol: "tcp", fromPort: 22, toPort: 22, cidrBlock: "0.0.0.0/0" },
        { ruleNo: 110, action: "deny", protocol: "tcp", fromPort: 3389, toPort: 3389, cidrBlock: "0.0.0.0/0" },
        { ruleNo: 120, action: "allow", protocol: "tcp", fromPort: 0, toPort: 65535, cidrBlock: "0.0.0.0/0" },
        { ruleNo: 130, action: "allow", protocol: "udp", fromPort: 0, toPort: 65535, cidrBlock: "0.0.0.0/0" },
        { ruleNo: 140, action: "allow", protocol: "icmp", fromPort: 0, toPort: 0, icmpType: -1, icmpCode: -1, cidrBlock: "0.0.0.0/0" },
    ],
    egress: [
        { ruleNo: 100, action: "allow", protocol: "-1", fromPort: 0, toPort: 0, cidrBlock: "0.0.0.0/0" },
    ],
    tags: { Name: "zenobase" },
});

// ---------- Security Groups ----------

const albSg = new aws.ec2.SecurityGroup("zenobase-alb-sg", {
    vpcId: vpc.id,
    description: "ALB - HTTPS from internet",
    ingress: [
        { protocol: "tcp", fromPort: 443, toPort: 443, cidrBlocks: ["0.0.0.0/0"], description: "HTTPS from internet" },
    ],
    egress: [
        { protocol: "-1", fromPort: 0, toPort: 0, cidrBlocks: ["0.0.0.0/0"], description: "All outbound" },
    ],
    tags: { Name: "zenobase-alb" },
});

const ecsSg = new aws.ec2.SecurityGroup("zenobase-ecs-sg", {
    vpcId: vpc.id,
    description: "ECS - app traffic from ALB",
    ingress: [
        { protocol: "tcp", fromPort: 9000, toPort: 9000, securityGroups: [albSg.id], description: "App traffic from ALB" },
    ],
    egress: [
        { protocol: "-1", fromPort: 0, toPort: 0, cidrBlocks: ["0.0.0.0/0"], description: "All outbound" },
    ],
    tags: { Name: "zenobase-ecs" },
});

const osSg = new aws.ec2.SecurityGroup("zenobase-os-sg", {
    vpcId: vpc.id,
    description: "OpenSearch - HTTPS from ECS",
    ingress: [
        { protocol: "tcp", fromPort: 443, toPort: 443, securityGroups: [ecsSg.id], description: "HTTPS from ECS" },
    ],
    egress: [
        { protocol: "-1", fromPort: 0, toPort: 0, cidrBlocks: ["0.0.0.0/0"], description: "All outbound" },
    ],
    tags: { Name: "zenobase-opensearch" },
});

// ---------- Bastion (for OpenSearch diagnostics) ----------

const bastionRole = new aws.iam.Role("zenobase-bastion-role", {
    assumeRolePolicy: JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Action: "sts:AssumeRole",
            Effect: "Allow",
            Principal: { Service: "ec2.amazonaws.com" },
        }],
    }),
    tags: { Name: "zenobase-bastion" },
});

new aws.iam.RolePolicyAttachment("zenobase-bastion-ssm", {
    role: bastionRole.name,
    policyArn: "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore",
});

const bastionInstanceProfile = new aws.iam.InstanceProfile("zenobase-bastion-profile", {
    role: bastionRole.name,
});

let bastionInstanceId: pulumi.Output<string> = pulumi.output("");

if (bastionEnabled) {
    const bastionSg = new aws.ec2.SecurityGroup("zenobase-bastion-sg", {
        vpcId: vpc.id,
        description: "Bastion - SSM only, no SSH",
        egress: [
            { protocol: "-1", fromPort: 0, toPort: 0, cidrBlocks: ["0.0.0.0/0"], description: "All outbound" },
        ],
        tags: { Name: "zenobase-bastion" },
    });

    new aws.ec2.SecurityGroupRule("zenobase-os-bastion-ingress", {
        type: "ingress",
        securityGroupId: osSg.id,
        protocol: "tcp",
        fromPort: 443,
        toPort: 443,
        sourceSecurityGroupId: bastionSg.id,
        description: "HTTPS from bastion",
    });

    const al2023Ami = aws.ec2.getAmi({
        mostRecent: true,
        owners: ["amazon"],
        filters: [
            { name: "name", values: ["al2023-ami-2023.*-arm64"] },
            { name: "architecture", values: ["arm64"] },
            { name: "virtualization-type", values: ["hvm"] },
        ],
    });

    const bastion = new aws.ec2.Instance("zenobase-bastion", {
        ami: al2023Ami.then(ami => ami.id),
        instanceType: "t4g.nano",
        subnetId: subnetA.id,
        vpcSecurityGroupIds: [bastionSg.id],
        associatePublicIpAddress: true, // reaches SSM through the internet gateway
        iamInstanceProfile: bastionInstanceProfile.name,
        tags: { Name: "zenobase-bastion" },
    });

    bastionInstanceId = bastion.id;
}

// ---------- ECR Repositories ----------

const ecrRepo = new aws.ecr.Repository("zenobase-api", {
    name: "zenobase-api",
    imageTagMutability: "IMMUTABLE",
    encryptionConfigurations: [{ encryptionType: "AES256" }],
});

new aws.ecr.LifecyclePolicy("zenobase-api-lifecycle", {
    repository: ecrRepo.name,
    policy: JSON.stringify({
        rules: [{
            rulePriority: 1,
            description: "Keep only the last 50 images",
            selection: {
                tagStatus: "any",
                countType: "imageCountMoreThan",
                countNumber: 50, // deploys are manual, so the running image can be many builds old
            },
            action: { type: "expire" },
        }],
    }),
}, { deleteBeforeReplace: true }); // otherwise deleting the old policy after the replacement removes the new one

// ---------- S3 buckets ----------

const denyInsecureTransport = (bucketArn: string) => ({
    Sid: "DenyInsecureTransport",
    Effect: "Deny",
    Principal: "*",
    Action: "s3:*",
    Resource: [bucketArn, `${bucketArn}/*`],
    Condition: { Bool: { "aws:SecureTransport": "false" } },
});

const snapshotsBucket = new aws.s3.Bucket("zeno-snapshots", {
    bucket: "zeno-snapshots",
}, { protect: true, retainOnDelete: true });

new aws.s3.BucketOwnershipControls("zeno-snapshots-ownership", {
    bucket: snapshotsBucket.id,
    rule: { objectOwnership: "BucketOwnerEnforced" },
});

const snapshotsVersioning = new aws.s3.BucketVersioning("zeno-snapshots-versioning", {
    bucket: snapshotsBucket.id,
    versioningConfiguration: { status: "Enabled" },
});

new aws.s3.BucketLifecycleConfiguration("zeno-snapshots-lifecycle", {
    bucket: snapshotsBucket.id,
    rules: [{
        id: "expire-noncurrent",
        status: "Enabled",
        filter: {},
        expiration: { expiredObjectDeleteMarker: true },
        noncurrentVersionExpiration: { noncurrentDays: 14 },
        abortIncompleteMultipartUpload: { daysAfterInitiation: 7 },
    }],
}, { dependsOn: [snapshotsVersioning] });

new aws.s3.BucketPolicy("zeno-snapshots-policy", {
    bucket: snapshotsBucket.id,
    policy: snapshotsBucket.arn.apply(arn => JSON.stringify({
        Version: "2012-10-17",
        Statement: [denyInsecureTransport(arn)],
    })),
});

// ---------- OpenSearch Service ----------

const osLogGroup = new aws.cloudwatch.LogGroup("zenobase-opensearch-logs", {
    name: "/zenobase/opensearch",
    retentionInDays: 30,
});

const ecsTaskRole = new aws.iam.Role("zenobase-ecs-task-role", {
    assumeRolePolicy: pulumi.all([accountId]).apply(([account]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Action: "sts:AssumeRole",
            Effect: "Allow",
            Principal: { Service: "ecs-tasks.amazonaws.com" },
            Condition: {
                StringEquals: { "aws:SourceAccount": account },
                // ECS doesn't support scoping SourceArn to a single cluster
                ArnLike: { "aws:SourceArn": `arn:aws:ecs:${region}:${account}:*` },
            },
        }],
    })),
    tags: { Name: "zenobase-ecs-task" },
});

const osSnapshotRole = new aws.iam.Role("zenobase-os-snapshot-role", {
    assumeRolePolicy: JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Action: "sts:AssumeRole",
            Effect: "Allow",
            Principal: { Service: "es.amazonaws.com" },
        }],
    }),
    tags: { Name: "zenobase-os-snapshot" },
});

new aws.cloudwatch.LogResourcePolicy("zenobase-opensearch-log-policy", {
    policyName: "zenobase-opensearch-log-policy",
    policyDocument: pulumi.all([accountId]).apply(([account]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Principal: { Service: "es.amazonaws.com" },
            Action: ["logs:PutLogEvents", "logs:CreateLogStream"],
            Resource: `arn:aws:logs:${region}:${account}:log-group:/zenobase/opensearch:*`,
        }],
    })),
});

const osDomain = new aws.opensearch.Domain(`zenobase-os-${opensearchDomain}`, {
    domainName: opensearchDomain,
    engineVersion: opensearchVersion,
    clusterConfig: {
        instanceType: opensearchInstanceType,
        instanceCount: 1,
    },
    ebsOptions: {
        ebsEnabled: true,
        volumeSize: 20,
        volumeType: "gp3",
    },
    vpcOptions: {
        subnetIds: [subnetA.id],
        securityGroupIds: [osSg.id],
    },
    domainEndpointOptions: {
        enforceHttps: true,
        tlsSecurityPolicy: "Policy-Min-TLS-1-2-PFS-2023-10",
    },
    nodeToNodeEncryption: {
        enabled: true,
    },
    encryptAtRest: {
        enabled: true,
    },
    accessPolicies: pulumi.all([accountId, ecsTaskRole.arn, bastionRole.arn]).apply(([account, taskArn, bastionArn]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Principal: { AWS: bastionEnabled ? [taskArn, bastionArn] : [taskArn] },
            Action: "es:ESHttp*",
            Resource: `arn:aws:es:${region}:${account}:domain/${opensearchDomain}/*`,
        }],
    })),
    logPublishingOptions: [
        {
            logType: "ES_APPLICATION_LOGS",
            cloudwatchLogGroupArn: osLogGroup.arn,
        },
        {
            logType: "INDEX_SLOW_LOGS",
            cloudwatchLogGroupArn: osLogGroup.arn,
        },
        {
            logType: "SEARCH_SLOW_LOGS",
            cloudwatchLogGroupArn: osLogGroup.arn,
        },
    ],
    tags: { Name: opensearchDomain },
}, { retainOnDelete: true });

new aws.iam.RolePolicy("zenobase-os-snapshot-policy", {
    role: osSnapshotRole.id,
    policy: snapshotsBucket.arn.apply(arn => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Action: ["s3:GetObject", "s3:PutObject", "s3:ListBucket", "s3:DeleteObject"],
            Resource: [arn, `${arn}/*`],
        }],
    })),
});

if (bastionEnabled) {
    new aws.iam.RolePolicy("zenobase-bastion-opensearch", {
        role: bastionRole.name,
        policy: pulumi.all([osDomain.arn, osSnapshotRole.arn]).apply(([domainArn, snapshotRoleArn]) => JSON.stringify({
            Version: "2012-10-17",
            Statement: [
                {
                    Effect: "Allow",
                    Action: "es:ESHttp*",
                    Resource: `${domainArn}/*`,
                },
                {
                    Effect: "Allow",
                    Action: "iam:PassRole",
                    Resource: snapshotRoleArn,
                },
            ],
        })),
    });
}

// ---------- IAM ----------

const ecsExecutionRole = new aws.iam.Role("zenobase-ecs-execution-role", {
    assumeRolePolicy: JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Action: "sts:AssumeRole",
            Effect: "Allow",
            Principal: { Service: "ecs-tasks.amazonaws.com" },
        }],
    }),
    tags: { Name: "zenobase-ecs-execution" },
});

new aws.iam.RolePolicyAttachment("zenobase-ecs-execution-policy", {
    role: ecsExecutionRole.name,
    policyArn: "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy",
});

new aws.iam.RolePolicy("zenobase-ecs-execution-secrets", {
    role: ecsExecutionRole.id,
    policy: pulumi.all([accountId]).apply(([account]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Action: ["secretsmanager:GetSecretValue"],
            Resource: [`arn:aws:secretsmanager:${region}:${account}:secret:zenobase/*`],
        }],
    })),
});

new aws.iam.RolePolicy("zenobase-ecs-task-policy", {
    role: ecsTaskRole.id,
    policy: pulumi.all([osSnapshotRole.arn, osDomain.arn]).apply(([snapshotRoleArn, domainArn]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [
            {
                Effect: "Allow",
                Action: ["iam:PassRole"],
                Resource: [snapshotRoleArn],
            },
            {
                Effect: "Allow",
                Action: ["es:ESHttpGet", "es:ESHttpPut", "es:ESHttpPost", "es:ESHttpDelete", "es:ESHttpHead"],
                Resource: [`${domainArn}/*`],
            },
        ],
    })),
});

// ---------- ALB ----------

const albLogsBucket = new aws.s3.Bucket("zenobase-lb-logs", {
    bucket: "zenobase-lb-logs",
    tags: { Name: "zenobase-lb-logs" },
});

new aws.s3.BucketLifecycleConfiguration("zenobase-lb-logs-lifecycle", {
    bucket: albLogsBucket.id,
    rules: [{
        id: "expire-logs",
        status: "Enabled",
        expiration: { days: 90 },
        noncurrentVersionExpiration: { noncurrentDays: 7 },
    }],
});

new aws.s3.BucketVersioning("zenobase-lb-logs-versioning", {
    bucket: albLogsBucket.id,
    versioningConfiguration: { status: "Enabled" },
});

const elbAccount = aws.elb.getServiceAccount();

const albLogsBucketPolicy = new aws.s3.BucketPolicy("zenobase-lb-logs-policy", {
    bucket: albLogsBucket.id,
    policy: pulumi.all([albLogsBucket.arn, elbAccount.then(a => a.arn)]).apply(([bucketArn, elbArn]) =>
        JSON.stringify({
            Version: "2012-10-17",
            Statement: [
                {
                    Effect: "Allow",
                    Principal: { AWS: elbArn },
                    Action: "s3:PutObject",
                    Resource: `${bucketArn}/*`,
                },
                denyInsecureTransport(bucketArn),
            ],
        }),
    ),
});

const alb = new aws.lb.LoadBalancer("zenobase-alb", {
    internal: false,
    loadBalancerType: "application",
    securityGroups: [albSg.id],
    subnets: [subnetA.id, subnetB.id],
    dropInvalidHeaderFields: true,
    enableDeletionProtection: true,
    accessLogs: {
        bucket: albLogsBucket.bucket,
        enabled: true,
    },
    tags: { Name: "zenobase" },
}, { dependsOn: [albLogsBucketPolicy] });

const tg = new aws.lb.TargetGroup("zenobase-tg", {
    port: 9000,
    protocol: "HTTP",
    vpcId: vpc.id,
    targetType: "ip",
    healthCheck: {
        path: "/observe/health/ready",
        port: "9000",
        protocol: "HTTP",
        healthyThreshold: 2,
        unhealthyThreshold: 3,
        timeout: 5,
        interval: 10,
    },
    deregistrationDelay: 60,
    tags: { Name: "zenobase" },
});

const httpsListener = new aws.lb.Listener("zenobase-https", {
    loadBalancerArn: alb.arn,
    port: 443,
    protocol: "HTTPS",
    certificateArn: certificateArn,
    sslPolicy: "ELBSecurityPolicy-TLS13-1-3-2021-06",
    defaultActions: [{
        type: "forward",
        targetGroupArn: tg.arn,
    }],
});

// ---------- WAF ----------

// Uncomment to block specific IP addresses (must be declared before the WebAcl):
// const wafBlockedIps = new aws.wafv2.IpSet("zenobase-blocked-ips", {
//     scope: "REGIONAL",
//     ipAddressVersion: "IPV4",
//     addresses: ["1.2.3.4/32", "5.6.0.0/16"],
//     tags: { Name: "zenobase" },
// });

const waf = new aws.wafv2.WebAcl("zenobase-waf", {
    scope: "REGIONAL",
    defaultAction: { allow: {} },
    visibilityConfig: {
        cloudwatchMetricsEnabled: true,
        metricName: "zenobase-waf",
        sampledRequestsEnabled: true,
    },
    rules: [
        // Uncomment to block specific IP addresses (also uncomment the IpSet above):
        // {
        //     name: "blocked-ips",
        //     priority: 0,
        //     action: { block: {} },
        //     statement: { ipSetReferenceStatement: { arn: wafBlockedIps.arn } },
        //     visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "blocked-ips", sampledRequestsEnabled: true },
        // },
        {
            name: "aws-common",
            priority: 1,
            overrideAction: { none: {} },
            statement: {
                managedRuleGroupStatement: { vendorName: "AWS", name: "AWSManagedRulesCommonRuleSet" },
            },
            visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "aws-common", sampledRequestsEnabled: true },
        },
        {
            name: "aws-known-bad-inputs",
            priority: 2,
            overrideAction: { none: {} },
            statement: {
                managedRuleGroupStatement: { vendorName: "AWS", name: "AWSManagedRulesKnownBadInputsRuleSet" },
            },
            visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "aws-known-bad-inputs", sampledRequestsEnabled: true },
        },
        {
            name: "rate-limit-general",
            priority: 3,
            action: { block: {} },
            statement: {
                rateBasedStatement: {
                    limit: 1000,
                    aggregateKeyType: "IP",
                    evaluationWindowSec: 300,
                },
            },
            visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "rate-limit-general", sampledRequestsEnabled: true },
        },
        // Uncomment to block a specific user agent (inline, no separate resource needed):
        // {
        //     name: "blocked-useragent",
        //     priority: 3,
        //     action: { block: {} },
        //     statement: {
        //         byteMatchStatement: {
        //             searchString: "badbot",
        //             fieldToMatch: { singleHeader: { name: "user-agent" } },
        //             textTransformations: [{ priority: 0, type: "LOWERCASE" }],
        //             positionalConstraint: "CONTAINS",
        //         },
        //     },
        //     visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "blocked-useragent", sampledRequestsEnabled: true },
        // },
        // Uncomment to block by country (ISO 3166-1 alpha-2 codes):
        // {
        //     name: "blocked-countries",
        //     priority: 4,
        //     action: { block: {} },
        //     statement: {
        //         geoMatchStatement: { countryCodes: ["CN", "RU"] },
        //     },
        //     visibilityConfig: { cloudwatchMetricsEnabled: true, metricName: "blocked-countries", sampledRequestsEnabled: true },
        // },
    ],
    tags: { Name: "zenobase" },
});

new aws.wafv2.WebAclAssociation("zenobase-waf-alb", {
    resourceArn: alb.arn,
    webAclArn: waf.arn,
});

const wafLogGroup = new aws.cloudwatch.LogGroup("zenobase-waf-logs", {
    name: "aws-waf-logs-zenobase", // WAF requires the aws-waf-logs- prefix
    retentionInDays: 90,
});

const wafLogPolicy = new aws.cloudwatch.LogResourcePolicy("zenobase-waf-log-policy", {
    policyName: "zenobase-waf-log-policy",
    policyDocument: pulumi.all([accountId, wafLogGroup.arn]).apply(([account, groupArn]) => JSON.stringify({
        Version: "2012-10-17",
        Statement: [{
            Effect: "Allow",
            Principal: { Service: "delivery.logs.amazonaws.com" },
            Action: ["logs:CreateLogStream", "logs:PutLogEvents"],
            Resource: `${groupArn}:*`,
            Condition: {
                StringEquals: { "aws:SourceAccount": account },
                ArnLike: { "aws:SourceArn": `arn:aws:logs:${region}:${account}:*` },
            },
        }],
    })),
});

new aws.wafv2.WebAclLoggingConfiguration("zenobase-waf-logging", {
    resourceArn: waf.arn,
    logDestinationConfigs: [wafLogGroup.arn],
    redactedFields: [
        { singleHeader: { name: "authorization" } },
        { singleHeader: { name: "cookie" } },
    ],
}, { dependsOn: [wafLogPolicy] });

// ---------- Secrets Manager ----------

const apiConfig = new aws.secretsmanager.Secret("zenobase-prod-api-config", {
    name: "zenobase/prod/zenobase-api-config",
    description: "Zenobase API application configuration",
});

// ---------- CloudWatch Log Groups ----------

const apiLogGroup = new aws.cloudwatch.LogGroup("zenobase-api-logs", {
    name: "/zenobase/api",
    retentionInDays: 365,
});

// Masks email addresses in new log events; reading them unmasked needs logs:Unmask.
const emailIdentifier = "arn:aws:dataprotection::aws:data-identifier/EmailAddress";
for (const [name, logGroup] of Object.entries({ api: apiLogGroup, opensearch: osLogGroup })) {
    new aws.cloudwatch.LogDataProtectionPolicy(`zenobase-${name}-logs-data-protection`, {
        logGroupName: logGroup.name,
        policyDocument: JSON.stringify({
            Name: "mask-email-addresses",
            Version: "2021-06-01",
            Statement: [
                {
                    Sid: "Audit",
                    DataIdentifier: [emailIdentifier],
                    Operation: { Audit: { FindingsDestination: {} } },
                },
                {
                    Sid: "Deidentify",
                    DataIdentifier: [emailIdentifier],
                    Operation: { Deidentify: { MaskConfig: {} } },
                },
            ],
        }),
    });
}

// ---------- ECS Fargate ----------

const cluster = new aws.ecs.Cluster("zenobase-cluster", {
    name: "zenobase",
    // Off: ~$10/month for 38 custom metrics; AWS/ECS, ALB and Zenobase/Jvm metrics already cover monitoring.
    settings: [{ name: "containerInsights", value: "disabled" }],
    tags: { Name: "zenobase" },
});

new aws.iam.RolePolicy("zenobase-github-actions-policy", {
    role: ghActionsRole.name,
    policy: pulumi.all([ecrRepo.arn, ecsExecutionRole.arn, ecsTaskRole.arn]).apply(
        ([repoArn, execRoleArn, taskRoleArn]) => JSON.stringify({
            Version: "2012-10-17",
            Statement: [
                {
                    Effect: "Allow",
                    Action: "ecr:BatchGetImage", // the workflow checks that the image exists
                    Resource: repoArn,
                },
                {
                    Effect: "Allow",
                    Action: [
                        "ecs:RegisterTaskDefinition",
                        "ecs:DeregisterTaskDefinition",
                        "ecs:DescribeTaskDefinition",
                    ],
                    Resource: "*",
                },
                {
                    Effect: "Allow",
                    Action: [
                        "ecs:DescribeServices",
                        "ecs:UpdateService",
                    ],
                    Resource: `arn:aws:ecs:*:*:service/zenobase/*`,
                },
                {
                    Effect: "Allow",
                    Action: "iam:PassRole",
                    Resource: [execRoleArn, taskRoleArn],
                },
            ],
        }),
    ),
});

new aws.iam.RolePolicy("zenobase-github-actions-build-policy", {
    role: ghActionsBuildRole.name,
    policy: ecrRepo.arn.apply(repoArn => JSON.stringify({
        Version: "2012-10-17",
        Statement: [
            {
                Effect: "Allow",
                Action: "ecr:GetAuthorizationToken",
                Resource: "*",
            },
            {
                Effect: "Allow",
                Action: [
                    "ecr:BatchCheckLayerAvailability",
                    "ecr:PutImage",
                    "ecr:InitiateLayerUpload",
                    "ecr:UploadLayerPart",
                    "ecr:CompleteLayerUpload",
                    "ecr:BatchGetImage",
                    "ecr:GetDownloadUrlForLayer",
                ],
                Resource: repoArn,
            },
        ],
    })),
});

const opensearchReplayUrl = opensearchReplayDomain
    ? pulumi.output(aws.opensearch.getDomain({ domainName: opensearchReplayDomain })).apply(d => `https://${d.endpoint}`)
    : pulumi.output("");
const opensearchRebuildUrl = opensearchRebuildDomain
    ? pulumi.output(aws.opensearch.getDomain({ domainName: opensearchRebuildDomain })).apply(d => `https://${d.endpoint}`)
    : pulumi.output("");

const taskDefinition = new aws.ecs.TaskDefinition("zenobase-task", {
    family: "zenobase-api",
    requiresCompatibilities: ["FARGATE"],
    networkMode: "awsvpc",
    cpu: fargateCpu,
    memory: fargateMemory,
    runtimePlatform: {
        cpuArchitecture: "ARM64",
        operatingSystemFamily: "LINUX",
    },
    executionRoleArn: ecsExecutionRole.arn,
    taskRoleArn: ecsTaskRole.arn,
    containerDefinitions: pulumi.all([
        ecrRepo.repositoryUrl,
        osDomain.endpoint,
        osSnapshotRole.arn,
        apiConfig.arn,
        opensearchReplayUrl,
        opensearchRebuildUrl,
    ]).apply(([repoUrl, osEndpoint, snapshotRoleArn, secretArn, replayUrl, rebuildUrl]) =>
        JSON.stringify([{
            name: "api",
            image: `${repoUrl}:${imageTag}`,
            essential: true,
            readonlyRootFilesystem: true,
            portMappings: [{ containerPort: 9000, protocol: "tcp" }],
            environment: [
                { name: "AWS_REGION", value: region },
                { name: "OPENSEARCH_HOST", value: `https://${osEndpoint}` },
                { name: "OPENSEARCH_SNAPSHOT_BUCKET", value: opensearchSnapshotBucket },
                { name: "OPENSEARCH_SNAPSHOT_ROLE_ARN", value: snapshotRoleArn },
                { name: "OPENSEARCH_REPLAY", value: replayUrl },
                { name: "OPENSEARCH_REBUILD", value: rebuildUrl },
                { name: "WEB_HOSTNAME", value: webHostname },
                { name: "API_HOSTNAME", value: apiHostname },
                { name: "SENTRY_DSN", value: sentryDsn },
                { name: "SENTRY_RELEASE", value: imageTag },
                { name: "SENTRY_TRACES_SAMPLE_RATE", value: sentryTracesSampleRate },
            ],
            secrets: [
                { name: "APPLICATION_CONF", valueFrom: secretArn },
            ],
            healthCheck: {
                command: ["CMD", "wget", "--quiet", "--tries=1", "--spider", "http://localhost:9000/observe/health/live"],
                interval: 30,
                timeout: 5,
                retries: 3,
                startPeriod: 60,
            },
            logConfiguration: {
                logDriver: "awslogs",
                options: {
                    "awslogs-region": region,
                    "awslogs-group": "/zenobase/api",
                    "awslogs-stream-prefix": "ecs",
                },
            },
        }]),
    ),
}, imageTag ? {} : { ignoreChanges: ["containerDefinitions"] });

new aws.ecs.Service("zenobase-service", {
    name: "zenobase-api",
    cluster: cluster.arn,
    taskDefinition: taskDefinition.arn,
    desiredCount: 1,
    launchType: "FARGATE",
    platformVersion: "LATEST",
    networkConfiguration: {
        subnets: [subnetA.id, subnetB.id],
        securityGroups: [ecsSg.id],
        assignPublicIp: true,
    },
    loadBalancers: [{
        targetGroupArn: tg.arn,
        containerName: "api",
        containerPort: 9000,
    }],
    // A replay or rebuild can take hours before the task is ready; a normal start shouldn't.
    healthCheckGracePeriodSeconds: opensearchReplayDomain || opensearchRebuildDomain ? 21600 : 300,
    deploymentCircuitBreaker: {
        enable: true,
        rollback: true,
    },
}, { dependsOn: [httpsListener] });

// ---------- CloudWatch Alarms ----------

const alarmTopic = new aws.sns.Topic("zenobase-alarms", {
    name: "zenobase-alarms",
    tags: { Name: "zenobase-alarms" },
});

if (alarmEmail) {
    new aws.sns.TopicSubscription("zenobase-alarms-email", {
        topic: alarmTopic.arn,
        protocol: "email",
        endpoint: alarmEmail,
    });
}

new aws.cloudwatch.MetricAlarm("zenobase-no-healthy-hosts", {
    alarmDescription: "ALB has no healthy targets",
    namespace: "AWS/ApplicationELB",
    metricName: "HealthyHostCount",
    dimensions: {
        LoadBalancer: alb.arnSuffix,
        TargetGroup: tg.arnSuffix,
    },
    statistic: "Maximum",
    period: 60,
    evaluationPeriods: 3,
    threshold: 1,
    comparisonOperator: "LessThanThreshold",
    treatMissingData: "breaching",
    alarmActions: [alarmTopic.arn],
});

new aws.cloudwatch.MetricAlarm("zenobase-5xx-errors", {
    alarmDescription: "ALB 5xx error rate is elevated",
    namespace: "AWS/ApplicationELB",
    metricName: "HTTPCode_Target_5XX_Count",
    dimensions: {
        LoadBalancer: alb.arnSuffix,
    },
    statistic: "Sum",
    period: 300,
    evaluationPeriods: 2,
    threshold: 10,
    comparisonOperator: "GreaterThanOrEqualToThreshold",
    treatMissingData: "notBreaching",
    alarmActions: [alarmTopic.arn],
});

new aws.cloudwatch.MetricAlarm("zenobase-elb-5xx-errors", {
    alarmDescription: "ALB is generating 5xx errors itself (targets unreachable, timing out or closing connections)",
    namespace: "AWS/ApplicationELB",
    metricName: "HTTPCode_ELB_5XX_Count",
    dimensions: {
        LoadBalancer: alb.arnSuffix,
    },
    statistic: "Sum",
    period: 300,
    evaluationPeriods: 2,
    threshold: 10,
    comparisonOperator: "GreaterThanOrEqualToThreshold",
    treatMissingData: "notBreaching", // only reported when nonzero
    alarmActions: [alarmTopic.arn],
});

const osAlarmDefaults = {
    namespace: "AWS/ES",
    dimensions: {
        ClientId: accountId,
        DomainName: osDomain.domainName,
    },
    // Keep the current state; zenobase-os-writes-blocked covers a domain that stops reporting.
    treatMissingData: "ignore",
    alarmActions: [alarmTopic.arn],
};

new aws.cloudwatch.MetricAlarm("zenobase-os-status-red", {
    ...osAlarmDefaults,
    alarmDescription: "OpenSearch cluster status is red: at least one primary shard is unallocated",
    metricName: "ClusterStatus.red",
    statistic: "Maximum",
    period: 60,
    evaluationPeriods: 3, // creating an index can turn the status red for a moment
    threshold: 1,
    comparisonOperator: "GreaterThanOrEqualToThreshold",
});

new aws.cloudwatch.MetricAlarm("zenobase-os-writes-blocked", {
    ...osAlarmDefaults,
    alarmDescription: "OpenSearch is blocking writes, or has stopped reporting metrics",
    metricName: "ClusterIndexWritesBlocked",
    statistic: "Maximum",
    period: 300,
    evaluationPeriods: 2,
    threshold: 1,
    comparisonOperator: "GreaterThanOrEqualToThreshold",
    treatMissingData: "breaching",
});

new aws.cloudwatch.MetricAlarm("zenobase-os-low-storage", {
    ...osAlarmDefaults,
    alarmDescription: "OpenSearch has less than 4 GiB of free storage; writes are blocked when it runs out",
    metricName: "FreeStorageSpace",
    statistic: "Minimum",
    period: 300,
    evaluationPeriods: 3,
    threshold: 4096, // MiB; excludes the 20% of the volume that AWS reserves. Replays have dropped to ~4.9 GB.
    comparisonOperator: "LessThanThreshold",
});

new aws.cloudwatch.MetricAlarm("zenobase-os-jvm-memory-pressure", {
    ...osAlarmDefaults,
    alarmDescription: "OpenSearch JVM memory pressure is above 92%; writes are blocked after 30 minutes",
    metricName: "JVMMemoryPressure",
    statistic: "Maximum",
    period: 60,
    evaluationPeriods: 10,
    threshold: 92,
    comparisonOperator: "GreaterThanThreshold",
});

// ---------- Exports ----------

export const ghActionsRoleArn = ghActionsRole.arn;
export const ghActionsBuildRoleArn = ghActionsBuildRole.arn;
export const vpcId = vpc.id;
export const albDnsName = alb.dnsName;
export const albArn = alb.arn;
export const ecrUrl = ecrRepo.repositoryUrl;
export const opensearchEndpoint = osDomain.endpoint;
export const opensearchSnapshotRoleArn = osSnapshotRole.arn;
export const ecsClusterName = cluster.name;
export const ecsServiceName = "zenobase-api";
export { bastionInstanceId };
