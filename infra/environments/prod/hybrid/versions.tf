terraform {
  required_version = ">= 1.10, < 2.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    # 전환 Lambda 코드(lambda/switch/index.py)를 zip 으로 묶는다
    archive = {
      source  = "hashicorp/archive"
      version = "~> 2.7"
    }
  }

  # 실제 저장 위치는 backend.hcl로 init 시 지정한다 (state 키 prod/hybrid/terraform.tfstate).
  backend "s3" {}
}
