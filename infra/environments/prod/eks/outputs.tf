output "cluster_name" {
  description = "팀에서 고정한 eks output 이름"
  value       = aws_eks_cluster.this.name
}

output "ecr_repository_url" {
  description = "앱 CI가 Docker 이미지를 push하는 ECR 주소"
  value       = aws_ecr_repository.app.repository_url
}

output "github_actions_role_arn" {
  description = "앱 저장소의 승인한 브랜치만 OIDC로 사용하는 CI 역할"
  value       = aws_iam_role.github_actions.arn
}

output "node_group_name" {
  value = aws_eks_node_group.this.node_group_name
}

output "manager_instance_id" {
  value = aws_instance.manager.id
}

output "manager_role_arn" {
  value = aws_iam_role.manager.arn
}

output "pod_identity_role_arns" {
  value = { for name, role in aws_iam_role.pod : name => role.arn }
}
