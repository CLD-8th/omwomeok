# Elastic IP(공인 IP)는 내보내지 않는다 (룰북). 필요하면 화면 공유를 끈 상태에서 콘솔 · CLI 로 확인한다.

output "hub_instance_id" {
  description = "Session Manager 접속 대상 (aws ssm start-session --target <id>)"
  value       = aws_instance.hub.id
}

output "hub_security_group_id" {
  description = "허브 SG — ALB SG → 30080 규칙을 붙일 대상"
  value       = aws_security_group.hub.id
}

output "alb_security_group_id" {
  description = "ALB SG — manifests 의 TargetGroupBinding networking.ingress groupID (<alb_sg_id>)"
  value       = aws_security_group.alb.id
}

output "target_group_names" {
  description = "대상 그룹 A (온프레미스) · B (EKS) 이름"
  value       = { onprem = aws_lb_target_group.onprem.name, eks = aws_lb_target_group.eks.name }
}

# ALB DNS 이름은 내보내지 않는다 (룰북: 문서에는 <alb_dns>). 필요하면 콘솔 · CLI 로 확인한다.

output "tunnel_cidr" {
  description = "터널 대역"
  value       = var.tunnel_cidr
}

# 경보 ARN 은 계정 ID 가 들어가서 내보내지 않는다 (룰북). 전환 Lambda 는 같은 루트에서
# aws_cloudwatch_metric_alarm.onprem_pending.arn 을 직접 참조한다.
output "onprem_pending_alarm_name" {
  description = "Pending 경보 이름"
  value       = aws_cloudwatch_metric_alarm.onprem_pending.alarm_name
}

# 전환 (ADR-005 · ADR-011) — ARN 대신 이름만 내보낸다
output "switch_function_name" {
  description = "전환 Lambda 이름 (aws lambda invoke --function-name)"
  value       = aws_lambda_function.switch.function_name
}

output "switch_topic_name" {
  description = "전환 SNS 주제 이름"
  value       = aws_sns_topic.switch.name
}

output "switch_alarm_names" {
  description = "ALARM 이 되면 0:100 전환을 일으키는 경보"
  value       = local.switch_alarm_names
}
