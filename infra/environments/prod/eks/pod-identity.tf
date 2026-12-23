locals {
  pod_identities = {
    alb-controller   = { namespace = "kube-system", service_account = "aws-load-balancer-controller" }
    ebs-csi          = { namespace = "kube-system", service_account = "ebs-csi-controller-sa" }
    external-secrets = { namespace = "external-secrets", service_account = "external-secrets" }
    omwomeok-api     = { namespace = "omwomeok", service_account = "omwomeok-api" }
    # 과제 01 Node 자동 확장 (ADR-012) · manifests 의 clusters/eks/cluster-autoscaler.yml 과 ServiceAccount 이름을 맞춤
    cluster-autoscaler = { namespace = "kube-system", service_account = "cluster-autoscaler" }
  }
}

data "aws_iam_policy_document" "pod_trust" {
  for_each = local.pod_identities
  statement {
    actions = ["sts:AssumeRole", "sts:TagSession"]
    principals {
      type        = "Service"
      identifiers = ["pods.eks.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/kubernetes-namespace"
      values   = [each.value.namespace]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/kubernetes-service-account"
      values   = [each.value.service_account]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:RequestTag/eks-cluster-name"
      values   = ["${local.name}-eks"]
    }
  }
}

resource "aws_iam_role" "pod" {
  for_each             = local.pod_identities
  name                 = "${local.name}-pod-${each.value.service_account}"
  assume_role_policy   = data.aws_iam_policy_document.pod_trust[each.key].json
  permissions_boundary = var.permissions_boundary_arn
}

resource "aws_eks_pod_identity_association" "this" {
  # EBS의 association은 EKS add-on이 관리하므로 여기서 중복 생성하지 않는다.
  for_each        = { for key, value in local.pod_identities : key => value if key != "ebs-csi" }
  cluster_name    = aws_eks_cluster.this.name
  namespace       = each.value.namespace
  service_account = each.value.service_account
  role_arn        = aws_iam_role.pod[each.key].arn
  depends_on      = [aws_eks_addon.before_nodes]
}

resource "aws_iam_policy" "alb_controller" {
  name = "${local.name}-pod-aws-load-balancer-controller-target-binding"
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "DiscoverNetworkAndTargets"
        Effect = "Allow"
        Action = [
          "ec2:DescribeAvailabilityZones",
          "ec2:DescribeInstances",
          "ec2:DescribeNetworkInterfaces",
          "ec2:DescribeSecurityGroups",
          "ec2:DescribeSubnets",
          "ec2:DescribeTags",
          "ec2:DescribeVpcs",
          "elasticloadbalancing:DescribeTargetGroups",
          "elasticloadbalancing:DescribeTargetHealth",
        ]
        Resource = "*"
      },
      {
        Sid      = "ManageTeamEKSTargets"
        Effect   = "Allow"
        Action   = ["elasticloadbalancing:RegisterTargets", "elasticloadbalancing:DeregisterTargets"]
        Resource = "arn:aws:elasticloadbalancing:${var.aws_region}:${var.aws_account_id}:targetgroup/${local.name}-tg-eks/*"
      },
      {
        Sid    = "ManageTeamEKSIngressRules"
        Effect = "Allow"
        Action = ["ec2:AuthorizeSecurityGroupIngress", "ec2:RevokeSecurityGroupIngress"]
        Resource = [
          data.aws_security_group.app.arn,
          "arn:aws:ec2:${var.aws_region}:${var.aws_account_id}:security-group/${aws_eks_cluster.this.vpc_config[0].cluster_security_group_id}",
        ]
      },
    ]
  })
}

resource "aws_iam_role_policy_attachment" "alb_controller" {
  role       = aws_iam_role.pod["alb-controller"].name
  policy_arn = aws_iam_policy.alb_controller.arn
}

resource "aws_iam_role_policy_attachment" "ebs_csi" {
  role       = aws_iam_role.pod["ebs-csi"].name
  policy_arn = "arn:aws:iam::aws:policy/AmazonEBSCSIDriverPolicyV2"
}

data "aws_iam_policy_document" "external_secrets" {
  count = var.enable_app_data_access ? 1 : 0
  statement {
    actions   = ["secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"]
    resources = [for secret in data.aws_secretsmanager_secret.app_data : secret.arn]
  }

  dynamic "statement" {
    for_each = var.db_secret_kms_key_arn == null ? [] : [var.db_secret_kms_key_arn]
    content {
      actions   = ["kms:Decrypt"]
      resources = [statement.value]
      condition {
        test     = "StringEquals"
        variable = "kms:ViaService"
        values   = ["secretsmanager.${var.aws_region}.amazonaws.com"]
      }
    }
  }
}

resource "aws_iam_role_policy" "external_secrets" {
  count  = var.enable_app_data_access ? 1 : 0
  name   = "${local.name}-pod-external-secrets-read"
  role   = aws_iam_role.pod["external-secrets"].id
  policy = data.aws_iam_policy_document.external_secrets[0].json
}

# ADR-004 B안 (11/30): 사진은 두 환경 모두 S3 하나 · 전환 중에도 EKS 가 업로드하므로 읽기 · 쓰기 · 삭제를 팀 사진 버킷에만 준다.
data "aws_iam_policy_document" "omwomeok_app" {
  count = var.image_bucket_name != null ? 1 : 0
  statement {
    actions   = ["s3:GetObject", "s3:PutObject", "s3:DeleteObject"]
    resources = ["arn:aws:s3:::${var.image_bucket_name}/*"]
  }
}

resource "aws_iam_role_policy" "omwomeok_app" {
  count  = var.image_bucket_name != null ? 1 : 0
  name   = "${local.name}-pod-omwomeok-api-image-rw"
  role   = aws_iam_role.pod["omwomeok-api"].id
  policy = data.aws_iam_policy_document.omwomeok_app[0].json
}

# 과제 01 Cluster Autoscaler : 조회는 범위를 좁힐 수 없어 * , 노드 수 변경은 팀 노드 그룹의 Auto Scaling 그룹 하나에만 준다.
data "aws_iam_policy_document" "cluster_autoscaler" {
  statement {
    sid = "DiscoverNodeGroups"
    actions = [
      "autoscaling:DescribeAutoScalingGroups",
      "autoscaling:DescribeAutoScalingInstances",
      "autoscaling:DescribeLaunchConfigurations",
      "autoscaling:DescribeScalingActivities",
      "autoscaling:DescribeTags",
      "ec2:DescribeImages",
      "ec2:DescribeInstanceTypes",
      "ec2:DescribeLaunchTemplateVersions",
      "ec2:GetInstanceTypesFromInstanceRequirements",
      "eks:DescribeNodegroup",
    ]
    resources = ["*"]
  }
  statement {
    sid       = "ScaleTeamNodeGroupOnly"
    actions   = ["autoscaling:SetDesiredCapacity", "autoscaling:TerminateInstanceInAutoScalingGroup"]
    resources = ["arn:aws:autoscaling:${var.aws_region}:${var.aws_account_id}:autoScalingGroup:*:autoScalingGroupName/${aws_eks_node_group.this.resources[0].autoscaling_groups[0].name}"]
  }
}

resource "aws_iam_role_policy" "cluster_autoscaler" {
  name   = "${local.name}-pod-cluster-autoscaler-scale"
  role   = aws_iam_role.pod["cluster-autoscaler"].id
  policy = data.aws_iam_policy_document.cluster_autoscaler.json
}
