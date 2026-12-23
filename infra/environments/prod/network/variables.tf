variable "aws_account_id" {
  type        = string
  description = "과정에서 4팀에 지정한 AWS 계정 ID"

  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "AWS 계정 ID는 숫자 12자리여야 합니다."
  }
}

variable "nat_enabled" {
  type        = bool
  description = "업무 시간에 앱 서브넷의 NAT 게이트웨이와 인터넷 경로를 활성화합니다."
  default     = true
}
