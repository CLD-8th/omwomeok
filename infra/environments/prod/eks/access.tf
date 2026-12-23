resource "aws_eks_access_entry" "manager" {
  cluster_name  = aws_eks_cluster.this.name
  principal_arn = aws_iam_role.manager.arn
  type          = "STANDARD"
}

resource "aws_eks_access_policy_association" "manager" {
  cluster_name  = aws_eks_cluster.this.name
  principal_arn = aws_eks_access_entry.manager.principal_arn
  policy_arn    = "arn:aws:eks::aws:cluster-access-policy/AmazonEKSClusterAdminPolicy"

  access_scope {
    type = "cluster"
  }
}

resource "aws_eks_access_entry" "team" {
  # 초기 구축에서는 빈 map이므로 생성하지 않는다. manager의 관리자 접근은 항상 유지한다.
  for_each      = var.team_access_entries
  cluster_name  = aws_eks_cluster.this.name
  principal_arn = each.value.principal_arn
  type          = "STANDARD"
}

resource "aws_eks_access_policy_association" "team" {
  for_each      = var.team_access_entries
  cluster_name  = aws_eks_cluster.this.name
  principal_arn = aws_eks_access_entry.team[each.key].principal_arn
  policy_arn    = "arn:aws:eks::aws:cluster-access-policy/${each.value.policy_name}"

  access_scope {
    type = "cluster"
  }
}
