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
  description = "edge 루트 담당 팀원의 student_id (apply 실행자가 아니라 담당자로 고정)"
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

variable "maintenance_bucket_name" {
  description = "점검 페이지 버킷 (사진 버킷과 따로 둔다 · ADR-008)"
  type        = string
  default     = "<s3_bucket>"
}
