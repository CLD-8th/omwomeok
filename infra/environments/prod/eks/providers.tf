provider "aws" {
  region              = var.aws_region
  allowed_account_ids = [var.aws_account_id]

  default_tags {
    tags = local.tags
  }
}

locals {
  # 룰북: team0N-<env>-<resource>. 프로젝트 이름은 이름이 아니라 Project 태그로 붙인다.
  name = "team04-prod"
  # 자동 생성되는 하위 리소스에도 같은 태그를 명시적으로 전달한다.
  tags = {
    Team        = var.team_tag
    Project     = "omwomeok"
    Environment = "prod"
    ManagedBy   = "terraform"
    Owner       = var.owner_student_id
  }
}
