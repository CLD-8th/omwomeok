# 사진 버킷 (ADR-004 B안, 11/30) — 온프레미스 · EKS 두 환경이 S3 하나를 함께 쓴다.
# 앱이 S3 에서 읽어 응답으로 내려주므로(GetObject) 버킷은 완전히 비공개로 둔다.
# 접근: EKS = Pod Identity (eks 루트 team04-prod-pod-omwomeok-api-image-rw) · 온프레미스 = team04-onprem-app 키 (담당자 발급)

resource "aws_s3_bucket" "images" {
  bucket = var.image_bucket_name

  # 사진이 남아 있으면 destroy 가 실패한다 — 실수로 지우는 것을 막음. 정리할 때는 비운 뒤 destroy.
  force_destroy = false

  tags = { Name = var.image_bucket_name, Component = local.component }
}

# ACL 을 쓰지 않고 버킷 정책 · IAM 으로만 권한을 준다
resource "aws_s3_bucket_ownership_controls" "images" {
  bucket = aws_s3_bucket.images.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "images" {
  bucket                  = aws_s3_bucket.images.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "images" {
  bucket = aws_s3_bucket.images.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
    bucket_key_enabled = true
  }
}

# 실수로 덮어쓰거나 지운 사진을 되살릴 수 있게 버전을 남긴다 (데이터 손상 RPO)
resource "aws_s3_bucket_versioning" "images" {
  bucket = aws_s3_bucket.images.id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "images" {
  bucket = aws_s3_bucket.images.id

  rule {
    id     = "expire-old-versions"
    status = "Enabled"
    filter {}

    # 이전 버전은 정해진 일수만 보관 — 버킷이 계속 커지지 않게
    noncurrent_version_expiration {
      noncurrent_days = var.noncurrent_version_days
    }

    # 지워진 사진의 삭제 표시만 남은 것을 정리
    expiration {
      expired_object_delete_marker = true
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }

  depends_on = [aws_s3_bucket_versioning.images]
}

# HTTPS 가 아닌 요청은 거부
data "aws_iam_policy_document" "images" {
  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.images.arn,
      "${aws_s3_bucket.images.arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "images" {
  bucket = aws_s3_bucket.images.id
  policy = data.aws_iam_policy_document.images.json

  depends_on = [aws_s3_bucket_public_access_block.images]
}
