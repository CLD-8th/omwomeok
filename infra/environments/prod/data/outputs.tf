output "image_bucket_name" {
  description = "사진 버킷 이름 — eks 루트 image_bucket_name · manifests 의 S3_BUCKET 에 같은 값"
  value       = aws_s3_bucket.images.bucket
}

output "image_bucket_arn" {
  description = "사진 버킷 ARN — team04-onprem-app 키 권한 요청 때 담당자에게 전달"
  value       = aws_s3_bucket.images.arn
}
