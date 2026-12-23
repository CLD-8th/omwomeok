resource "aws_eks_cluster" "this" {
  name     = "${local.name}-eks"
  role_arn = aws_iam_role.cluster.arn
  version  = var.kubernetes_version

  # 기본 애드온 대신 addons.tf의 버전 고정 애드온을 사용한다.
  bootstrap_self_managed_addons = false

  access_config {
    authentication_mode                         = "API"
    bootstrap_cluster_creator_admin_permissions = false
  }

  upgrade_policy {
    support_type = "STANDARD"
  }

  kubernetes_network_config {
    service_ipv4_cidr = "172.20.0.0/16"
  }

  vpc_config {
    subnet_ids              = local.network.private_subnet_ids
    endpoint_private_access = true
    endpoint_public_access  = false
  }

  depends_on = [aws_iam_role_policy_attachment.cluster]

  lifecycle {
    precondition {
      condition     = length(local.network.private_subnet_ids) == 2
      error_message = "4팀 VPC에 두 가용 영역의 private 앱 서브넷이 필요합니다."
    }
    precondition {
      condition     = split(":", var.permissions_boundary_arn)[4] == var.aws_account_id
      error_message = "권한 경계와 배포 대상 AWS 계정이 다릅니다."
    }
  }
}

resource "aws_launch_template" "node" {
  name                   = "${local.name}-eks-node"
  update_default_version = true
  # 직접 SG를 지정하면 EKS가 클러스터 SG를 자동으로 붙이지 않으므로 둘 다 지정한다.
  vpc_security_group_ids = [
    aws_eks_cluster.this.vpc_config[0].cluster_security_group_id,
    local.network.app_security_group_id
  ]

  block_device_mappings {
    device_name = "/dev/xvda"
    ebs {
      volume_size           = 20
      volume_type           = "gp3"
      encrypted             = true
      delete_on_termination = true
    }
  }

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  dynamic "tag_specifications" {
    for_each = toset(["instance", "volume", "network-interface"])
    content {
      resource_type = tag_specifications.value
      tags          = merge(local.tags, { Name = "${local.name}-eks-node" })
    }
  }
}

# EKS가 자동 생성한 클러스터 SG에는 provider default_tags가 전파되지 않는다.
resource "aws_ec2_tag" "cluster_security_group" {
  for_each    = local.tags
  resource_id = aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  key         = each.key
  value       = each.value
}

resource "aws_eks_node_group" "this" {
  cluster_name    = aws_eks_cluster.this.name
  node_group_name = "${local.name}-workers"
  node_role_arn   = aws_iam_role.node.arn
  subnet_ids      = local.network.private_subnet_ids
  version         = var.kubernetes_version
  ami_type        = "AL2023_x86_64_STANDARD"
  capacity_type   = "ON_DEMAND"
  instance_types  = ["t3.medium"]

  # 노드 수의 주인 (ADR-012 · 과제 01) : 낮에는 Cluster Autoscaler 가 min ~ max 안에서 desired 를 바꾸고,
  # 19시 정지 · 09시 시작은 런북 절차 (Autoscaler 끄기 → min · desired 0 / min · desired 3 → Autoscaler 켜기) 로 바꾼다.
  # Terraform 은 처음 만들 때만 min · desired 를 정하고 그 뒤에는 되돌리지 않는다 (ADR-011 의 '가중치 값의 주인은 Lambda' 와 같은 원리).
  scaling_config {
    desired_size = var.node_desired_size
    min_size     = var.node_desired_size
    max_size     = 4
  }

  lifecycle {
    ignore_changes = [scaling_config[0].desired_size, scaling_config[0].min_size]
  }

  launch_template {
    id      = aws_launch_template.node.id
    version = tostring(aws_launch_template.node.latest_version)
  }

  update_config {
    max_unavailable = 1
  }

  depends_on = [aws_iam_role_policy_attachment.node, aws_eks_addon.before_nodes]
}

# Node Group 태그도 하위 Auto Scaling Group으로 자동 전파되지 않는다.
resource "aws_autoscaling_group_tag" "node" {
  # 태그 5개 + Cluster Autoscaler 가 노드 그룹을 찾는 태그 (룰북 '동작에 쓰이는 태그' · 과제 01)
  for_each = merge(local.tags, {
    "k8s.io/cluster-autoscaler/enabled"                      = "true"
    "k8s.io/cluster-autoscaler/${aws_eks_cluster.this.name}" = "owned"
  })
  autoscaling_group_name = aws_eks_node_group.this.resources[0].autoscaling_groups[0].name
  tag {
    key                 = each.key
    value               = each.value
    propagate_at_launch = true
  }
}
