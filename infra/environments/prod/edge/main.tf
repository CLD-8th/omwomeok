# 사용자 입구 (ADR-008): CloudFront 기본 주소 (*.cloudfront.net, HTTPS 기본 인증서) → ALB (hybrid 루트)
#   공용 Hosted Zone (<base_domain>) 은 Protected 라 학생 권한으로 레코드를 만들 수 없다
#   (<guard_policy> · Boundary: Protected 리소스의 route53:ChangeResourceRecordSets 거부).
#   강사가 omwomeok 레코드를 만들어 주면 그때 ACM (us-east-1) · aliases 를 더한다.
#   ALB 가 502 · 503 · 504 를 내면 (전환 중 · 계획 점검의 고정 응답 503) CloudFront 가
#   S3 의 점검 페이지를 503 으로 대신 보여 준다. ALB · 경보 · 전환 Lambda 는 건드리지 않는다.
#
# 다른 루트의 state 는 읽지 않고 (hybrid · eks 루트와 같음) 이름으로 AWS 에서 찾는다.

data "aws_lb" "app" {
  name = "${local.name}-alb"
}

# AWS 관리형 정책 (이름으로 찾음)
data "aws_cloudfront_cache_policy" "disabled" {
  name = "Managed-CachingDisabled"
}

data "aws_cloudfront_cache_policy" "optimized" {
  name = "Managed-CachingOptimized"
}

# Host 헤더만 빼고 다 넘긴다 (ALB 규칙은 경로 /* 만 보므로 Host 가 달라도 된다)
data "aws_cloudfront_origin_request_policy" "all_except_host" {
  name = "Managed-AllViewerExceptHostHeader"
}

locals {
  alb_origin_id         = "alb"
  maintenance_origin_id = "maintenance"
  maintenance_path      = "/maintenance/index.html"
}

# ── 점검 페이지 (S3, 비공개 · CloudFront 만 읽음) ───────

resource "aws_s3_bucket" "maintenance" {
  bucket        = var.maintenance_bucket_name
  force_destroy = true # 점검 페이지 한 장뿐이라 destroy 때 같이 지운다
  tags          = { Name = var.maintenance_bucket_name, Component = local.component }
}

resource "aws_s3_bucket_public_access_block" "maintenance" {
  bucket                  = aws_s3_bucket.maintenance.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_object" "maintenance_page" {
  bucket        = aws_s3_bucket.maintenance.id
  key           = trimprefix(local.maintenance_path, "/")
  source        = "${path.module}/maintenance/index.html"
  etag          = filemd5("${path.module}/maintenance/index.html")
  content_type  = "text/html; charset=utf-8"
  cache_control = "no-cache"
}

resource "aws_cloudfront_origin_access_control" "maintenance" {
  name                              = "${local.name}-maintenance-oac"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

resource "aws_s3_bucket_policy" "maintenance" {
  bucket = aws_s3_bucket.maintenance.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "CloudFrontReadOnly"
      Effect    = "Allow"
      Principal = { Service = "cloudfront.amazonaws.com" }
      Action    = "s3:GetObject"
      Resource  = "${aws_s3_bucket.maintenance.arn}/*"
      Condition = { StringEquals = { "AWS:SourceArn" = aws_cloudfront_distribution.site.arn } }
    }]
  })
}

# ── CloudFront ───────────────────────────────────────

resource "aws_cloudfront_distribution" "site" {
  enabled         = true
  comment         = "${local.name} site (ADR-008)"
  price_class     = "PriceClass_200" # 한국 포함 · 가장 비싼 지역 제외
  is_ipv6_enabled = false
  http_version    = "http2"

  # ALB 는 인증서 없이 HTTP 80 만 연다 (hybrid 루트). CloudFront → ALB 구간은 HTTP.
  origin {
    origin_id   = local.alb_origin_id
    domain_name = data.aws_lb.app.dns_name

    # 전환 중 응답이 없는 원본을 오래 붙잡지 않게 한 번만 · 짧게 시도한다
    connection_attempts = 1
    connection_timeout  = 5

    custom_origin_config {
      http_port              = 80
      https_port             = 443
      origin_protocol_policy = "http-only"
      origin_ssl_protocols   = ["TLSv1.2"]
    }
  }

  origin {
    origin_id                = local.maintenance_origin_id
    domain_name              = aws_s3_bucket.maintenance.bucket_regional_domain_name
    origin_access_control_id = aws_cloudfront_origin_access_control.maintenance.id
  }

  # 앱 전체 (예약 API · /version 포함) 는 캐시하지 않는다 (ADR-008 · ADR-002 측정)
  default_cache_behavior {
    target_origin_id         = local.alb_origin_id
    viewer_protocol_policy   = "redirect-to-https"
    allowed_methods          = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
    cached_methods           = ["GET", "HEAD"]
    cache_policy_id          = data.aws_cloudfront_cache_policy.disabled.id
    origin_request_policy_id = data.aws_cloudfront_origin_request_policy.all_except_host.id
    compress                 = true
  }

  ordered_cache_behavior {
    path_pattern           = "/maintenance/*"
    target_origin_id       = local.maintenance_origin_id
    viewer_protocol_policy = "redirect-to-https"
    allowed_methods        = ["GET", "HEAD"]
    cached_methods         = ["GET", "HEAD"]
    cache_policy_id        = data.aws_cloudfront_cache_policy.optimized.id
    compress               = true
  }

  # 원본 5xx (게이트웨이 계열) → 점검 페이지. 오류 응답은 5초만 기억해 복귀가 바로 보이게 한다.
  # 500 은 앱 오류라 그대로 보여 준다 (점검 페이지로 가리지 않음).
  dynamic "custom_error_response" {
    for_each = [502, 503, 504]
    content {
      error_code            = custom_error_response.value
      response_code         = 503
      response_page_path    = local.maintenance_path
      error_caching_min_ttl = 5
    }
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true
  }

  tags = { Name = "${local.name}-site", Component = local.component }
}
