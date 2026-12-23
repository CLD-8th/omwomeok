# 입구 ALB · 대상 그룹 2개 · 가중치 리스너 규칙 (ADR-011)
#   대상 그룹 A team04-prod-tg-onprem : 온프레미스 Node 터널 주소:30080 (유형 ip · AZ all · 허브 경유)
#   대상 그룹 B team04-prod-tg-eks    : EKS Pod 8080 (유형 ip · 대상은 ALB Controller 가 TargetGroupBinding 으로 등록)
# 평소 100:0 (온프레미스:EKS). 가중치는 전환 Lambda 가 바꾸는 값이라 Terraform 은 처음 만들 때만 정한다.

locals {
  alb_name = "${local.name}-alb"

  # ADR-011 Health check: /health · 15초 × 2
  alb_health_check = {
    path                = var.alb_health_check_path
    matcher             = "200"
    interval            = 15
    timeout             = 5
    healthy_threshold   = 2
    unhealthy_threshold = 2
  }

  # 인증서가 있으면 HTTPS 443 (+ 80 → 443 이동), 없으면 HTTP 80 하나로 시작한다.
  alb_https = var.alb_certificate_arn != null
}

# ── Security Group ───────────────────────────────────

resource "aws_security_group" "alb" {
  name        = "${local.alb_name}-sg"
  description = "Internet-facing ALB - HTTP/HTTPS in, on-prem 30080 and EKS pod 8080 out"
  vpc_id      = data.aws_vpc.this.id
  tags        = { Name = "${local.alb_name}-sg", Component = local.component }
}

resource "aws_vpc_security_group_ingress_rule" "alb_http" {
  security_group_id = aws_security_group.alb.id
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80
  cidr_ipv4         = "0.0.0.0/0"
  description       = "HTTP from internet"
  tags              = { Name = "${local.alb_name}-http", Component = local.component }
}

resource "aws_vpc_security_group_ingress_rule" "alb_https" {
  count             = local.alb_https ? 1 : 0
  security_group_id = aws_security_group.alb.id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
  description       = "HTTPS from internet"
  tags              = { Name = "${local.alb_name}-https", Component = local.component }
}

# 나가는 길은 대상 두 곳만 연다.
resource "aws_vpc_security_group_egress_rule" "alb_to_onprem" {
  security_group_id = aws_security_group.alb.id
  ip_protocol       = "tcp"
  from_port         = 30080
  to_port           = 30080
  cidr_ipv4         = var.tunnel_cidr
  description       = "On-prem NodePort 30080 via WireGuard hub"
  tags              = { Name = "${local.alb_name}-to-onprem", Component = local.component }
}

resource "aws_vpc_security_group_egress_rule" "alb_to_eks" {
  security_group_id            = aws_security_group.alb.id
  ip_protocol                  = "tcp"
  from_port                    = var.eks_target_port
  to_port                      = var.eks_target_port
  referenced_security_group_id = data.aws_security_group.app.id
  description                  = "EKS pods (app-sg) - inbound side is added by ALB Controller (TargetGroupBinding)"
  tags                         = { Name = "${local.alb_name}-to-eks", Component = local.component }
}

# 허브가 ALB → 온프레미스 패킷을 전달하므로 허브 SG 에서도 받아야 한다 (README 경로 표 1번).
resource "aws_vpc_security_group_ingress_rule" "hub_from_alb" {
  security_group_id            = aws_security_group.hub.id
  ip_protocol                  = "tcp"
  from_port                    = 30080
  to_port                      = 30080
  referenced_security_group_id = aws_security_group.alb.id
  description                  = "ALB to on-prem NodePort 30080 (forwarded)"
  tags                         = { Name = "${local.hub_name}-from-alb", Component = local.component }
}

# ── ALB ──────────────────────────────────────────────

resource "aws_lb" "this" {
  name                       = local.alb_name
  load_balancer_type         = "application"
  internal                   = false
  subnets                    = [data.aws_subnet.public_a.id, data.aws_subnet.public_c.id]
  security_groups            = [aws_security_group.alb.id]
  drop_invalid_header_fields = true
  enable_deletion_protection = false
  tags                       = { Name = local.alb_name, Component = local.component }
}

# ── 대상 그룹 ────────────────────────────────────────

resource "aws_lb_target_group" "onprem" {
  name                 = "${local.name}-tg-onprem"
  target_type          = "ip"
  protocol             = "HTTP"
  port                 = 30080
  vpc_id               = data.aws_vpc.this.id
  deregistration_delay = 30

  health_check {
    path                = local.alb_health_check.path
    matcher             = local.alb_health_check.matcher
    interval            = local.alb_health_check.interval
    timeout             = local.alb_health_check.timeout
    healthy_threshold   = local.alb_health_check.healthy_threshold
    unhealthy_threshold = local.alb_health_check.unhealthy_threshold
  }

  tags = { Name = "${local.name}-tg-onprem", Component = local.component }
}

# VPC 밖 사설 주소(192.168.200.x)라 availability_zone = "all"
resource "aws_lb_target_group_attachment" "onprem" {
  for_each          = toset(var.onprem_target_ips)
  target_group_arn  = aws_lb_target_group.onprem.arn
  target_id         = each.value
  port              = 30080
  availability_zone = "all"
}

# 이름은 eks 루트의 ALB Controller 권한(targetgroup/team04-prod-tg-eks/*)과 manifests 의 TargetGroupBinding 과 같아야 한다.
resource "aws_lb_target_group" "eks" {
  name                 = "${local.name}-tg-eks"
  target_type          = "ip"
  protocol             = "HTTP"
  port                 = var.eks_target_port
  vpc_id               = data.aws_vpc.this.id
  deregistration_delay = 30

  health_check {
    path                = local.alb_health_check.path
    matcher             = local.alb_health_check.matcher
    interval            = local.alb_health_check.interval
    timeout             = local.alb_health_check.timeout
    healthy_threshold   = local.alb_health_check.healthy_threshold
    unhealthy_threshold = local.alb_health_check.unhealthy_threshold
  }

  tags = { Name = "${local.name}-tg-eks", Component = local.component }
}

# ── 리스너 · 가중치 규칙 ─────────────────────────────
# 기본 동작은 404 고정 응답, 규칙 하나가 두 대상 그룹으로 가중치 전달 (ADR-011).

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.this.arn
  port              = 80
  protocol          = "HTTP"

  default_action {
    type = local.alb_https ? "redirect" : "fixed-response"

    dynamic "redirect" {
      for_each = local.alb_https ? [1] : []
      content {
        port        = "443"
        protocol    = "HTTPS"
        status_code = "HTTP_301"
      }
    }

    dynamic "fixed_response" {
      for_each = local.alb_https ? [] : [1]
      content {
        content_type = "text/plain"
        message_body = "Not Found"
        status_code  = "404"
      }
    }
  }

  tags = { Name = "${local.alb_name}-http", Component = local.component }
}

resource "aws_lb_listener" "https" {
  count             = local.alb_https ? 1 : 0
  load_balancer_arn = aws_lb.this.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.alb_certificate_arn

  default_action {
    type = "fixed-response"
    fixed_response {
      content_type = "text/plain"
      message_body = "Not Found"
      status_code  = "404"
    }
  }

  tags = { Name = "${local.alb_name}-https", Component = local.component }
}

resource "aws_lb_listener_rule" "app" {
  listener_arn = local.alb_https ? aws_lb_listener.https[0].arn : aws_lb_listener.http.arn
  priority     = 100

  action {
    type = "forward"
    forward {
      target_group {
        arn    = aws_lb_target_group.onprem.arn
        weight = 100
      }
      target_group {
        arn    = aws_lb_target_group.eks.arn
        weight = 0
      }
      stickiness {
        enabled  = false
        duration = 1
      }
    }
  }

  condition {
    path_pattern {
      values = ["/*"]
    }
  }

  # 가중치의 주인은 전환 Lambda (ADR-011). 콘솔에서 손으로 바꾸지 않는다.
  lifecycle {
    ignore_changes = [action]
  }

  tags = { Name = "${local.alb_name}-app", Component = local.component }
}
