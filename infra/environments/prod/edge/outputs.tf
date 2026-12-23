# 배포 ARN 은 계정 ID 가 들어가서 내보내지 않는다 (룰북).

output "site_url" {
  description = "사용자 접속 주소"
  value       = "https://${aws_cloudfront_distribution.site.domain_name}"
}

output "distribution_id" {
  description = "CloudFront 배포 ID (점검 페이지를 바꾼 뒤 무효화할 때)"
  value       = aws_cloudfront_distribution.site.id
}
