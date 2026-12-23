variable "aws_region" {
  description = "팀에서 사용하는 서울 리전"
  type        = string
  default     = "ap-northeast-2"

  validation {
    condition     = var.aws_region == "ap-northeast-2"
    error_message = "팀 설계의 리전은 ap-northeast-2입니다."
  }
}

variable "aws_account_id" {
  description = "실제 배포 대상 AWS 계정 ID. 다른 계정에 적용하는 실수를 막습니다."
  type        = string

  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "12자리 AWS 계정 ID를 입력하세요."
  }
}

variable "owner_student_id" {
  description = "hybrid 루트 담당 팀원의 student_id (apply 실행자가 아니라 담당자로 고정)"
  type        = string

  validation {
    condition     = can(regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$", var.owner_student_id)) && !startswith(var.owner_student_id, "REPLACE")
    error_message = "Owner에 확인된 식별자를 입력하세요."
  }
}

variable "team_tag" {
  description = "과정에서 4팀에 배정한 Team 태그 값"
  type        = string
  nullable    = false

  validation {
    condition     = var.team_tag == "34"
    error_message = "룰북에서 정한 4팀 Team 태그 값은 34입니다."
  }
}

variable "permissions_boundary_arn" {
  description = "기존 <permissions_boundary> 정책의 실제 ARN (정책 경로 포함)"
  type        = string

  validation {
    condition     = can(regex("^arn:aws:iam::[0-9]{12}:policy/(.*/)?<permissions_boundary>$", var.permissions_boundary_arn))
    error_message = "<permissions_boundary> 정책 ARN을 입력하세요."
  }
}

# ── 터널 (README 대역 표, 11/26 확정) ─────────────────

variable "tunnel_cidr" {
  description = "WireGuard 터널 대역. 허브 .1, Node 는 VM 주소 끝자리와 같게 (192.168.56.10 → 192.168.200.10)"
  type        = string
  default     = "192.168.200.0/24"

  validation {
    condition     = var.tunnel_cidr == "192.168.200.0/24"
    error_message = "터널 대역은 README 대역 표의 192.168.200.0/24 입니다. 바꾸려면 대역 표와 함께 바꿉니다."
  }
}

variable "wg_listen_port" {
  description = "허브 WireGuard ListenPort. 바꾸면 허브 설정 · 이 SG · VM 의 Endpoint 세 곳을 같은 값으로 바꾸고 ADR 에 남김"
  type        = number
  default     = 51820
}

variable "hub_instance_type" {
  description = "허브 EC2 크기. 트래픽이 적어 t3.micro 로 충분"
  type        = string
  default     = "t3.micro"
}

# 터널 대역 → 허브 경로를 넣을 라우팅 테이블 이름 (network 루트의 이름 규칙).
# public: ALB → 온프레미스 Node:30080 의 응답 경로와 Health check
# private-app: 관리용 EC2 · EKS 에서 온프레미스로 가는 응답 경로 (연결 점검용)
# DB 서브넷(RDS)을 만들면 그 라우팅 테이블 이름을 추가 — 온프레미스 Pod → RDS 의 돌아오는 길
variable "tunnel_route_table_names" {
  description = "터널 대역 경로를 추가할 라우팅 테이블의 Name 태그"
  type        = list(string)
  default     = ["team04-prod-public-rt", "team04-prod-private-app-rt"]
}

variable "enable_flow_logs" {
  description = "허브 ENI 의 VPC Flow Logs (ADR-006). <permissions_boundary> 가 로그 권한을 허용하는지 확인한 뒤 true"
  type        = bool
  default     = false
}

# ── 전환 (ADR-005 · ADR-011) ─────────────────────────

variable "slow_threshold_seconds" {
  description = "느림 경보(team04-prod-onprem-slow) 기준. 온프레미스 대상 그룹 응답 시간 p90 이 이 초를 넘으면 ALARM"
  type        = number
  default     = 2

  validation {
    condition     = var.slow_threshold_seconds > 0 && var.slow_threshold_seconds <= 30
    error_message = "0 초과 30 이하의 초 단위 값입니다."
  }
}

variable "enable_slow_switch" {
  description = "true 면 느림 경보도 0:100 전환을 일으킨다. 기본은 알림 전용 (전환 시간 측정 뒤 팀에서 결정)"
  type        = bool
  default     = false
}

# ── ALB (ADR-011) ────────────────────────────────────

variable "onprem_target_ips" {
  description = "대상 그룹 A 에 넣을 온프레미스 Node 터널 주소 (NodePort 30080 은 모든 Node 에서 열림)"
  type        = list(string)
  default     = ["192.168.200.10", "192.168.200.11", "192.168.200.12", "192.168.200.20", "192.168.200.21", "192.168.200.22"]

  validation {
    condition     = alltrue([for ip in var.onprem_target_ips : can(cidrhost("${ip}/32", 0)) && startswith(ip, "192.168.200.")])
    error_message = "대상은 터널 대역 192.168.200.0/24 안의 Node 주소입니다."
  }
}

variable "eks_target_port" {
  description = "EKS 앱 컨테이너 포트 (Dockerfile EXPOSE · TargetGroupBinding networking 과 같게)"
  type        = number
  default     = 8080
}

variable "alb_health_check_path" {
  description = "두 대상 그룹 공통 Health check 경로 (앱의 /health, DB 포함)"
  type        = string
  default     = "/health"
}

variable "alb_certificate_arn" {
  description = "ALB 용 ACM 인증서 ARN (서울, ADR-008). 비우면 HTTP 80 만 · 넣으면 HTTPS 443 + 80 → 443 이동"
  type        = string
  default     = null
}
