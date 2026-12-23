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
  description = "data 루트 담당 팀원의 student_id (apply 실행자가 아니라 담당자로 고정)"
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

variable "image_bucket_name" {
  description = "사진 버킷 이름 (룰북: team04-<용도>-<만든 날짜>). 만든 뒤에는 바꾸지 않음 — 바꾸면 버킷이 새로 만들어짐"
  type        = string

  validation {
    condition     = can(regex("^team04-images-2026[0-9]{4}$", var.image_bucket_name))
    error_message = "사진 버킷 이름은 team04-images-<YYYYMMDD> 형식입니다 (예: <s3_bucket>)."
  }
}

variable "noncurrent_version_days" {
  description = "덮어쓰거나 지운 사진의 이전 버전을 보관하는 일수 (실수로 지운 사진 복구용)"
  type        = number
  default     = 7
}
