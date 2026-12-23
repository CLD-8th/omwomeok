terraform {
  required_version = ">= 1.11, < 2.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }

  # 실제 저장 위치는 backend.hcl로 init 시 지정한다 (state 키 prod/data/terraform.tfstate).
  backend "s3" {}
}
