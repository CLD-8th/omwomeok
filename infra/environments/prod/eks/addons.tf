locals {
  before_node_addons = toset(["vpc-cni", "kube-proxy", "eks-pod-identity-agent"])
  after_node_addons  = toset(["coredns", "aws-ebs-csi-driver", "metrics-server"])
}

# DaemonSet 애드온은 노드가 생기기 전에 등록한다.
resource "aws_eks_addon" "before_nodes" {
  for_each                    = local.before_node_addons
  cluster_name                = aws_eks_cluster.this.name
  addon_name                  = each.value
  addon_version               = var.addon_versions[each.value]
  resolve_conflicts_on_create = "OVERWRITE"
  resolve_conflicts_on_update = "PRESERVE"
}

# CoreDNS 등 Deployment 애드온은 실행할 노드가 준비된 후 설치한다.
resource "aws_eks_addon" "after_nodes" {
  for_each                    = local.after_node_addons
  cluster_name                = aws_eks_cluster.this.name
  addon_name                  = each.value
  addon_version               = var.addon_versions[each.value]
  resolve_conflicts_on_create = "OVERWRITE"
  resolve_conflicts_on_update = "PRESERVE"

  # 일반 Pod의 IMDS 접근은 막고, 노드 드라이버만 호스트 네트워크를 사용한다.
  # 실제 버전을 정한 뒤 EKS add-on configuration schema에서 이 필드를 재확인한다.
  configuration_values = each.value == "aws-ebs-csi-driver" ? jsonencode({
    controller = { extraVolumeTags = merge(local.tags, { ManagedBy = "kubernetes" }) }
    node       = { hostNetwork = true }
  }) : null

  dynamic "pod_identity_association" {
    for_each = each.value == "aws-ebs-csi-driver" ? [1] : []
    content {
      role_arn        = aws_iam_role.pod["ebs-csi"].arn
      service_account = "ebs-csi-controller-sa"
    }
  }

  depends_on = [aws_eks_node_group.this, aws_iam_role_policy_attachment.ebs_csi]
}
