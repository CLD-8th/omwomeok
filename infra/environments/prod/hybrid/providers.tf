provider "aws" {
  region              = var.aws_region
  allowed_account_ids = [var.aws_account_id]

  default_tags {
    tags = local.tags
  }
}

locals {
  # 룰북: team0N-<env>-<resource>. 프로젝트 이름은 이름이 아니라 Project 태그로 붙인다.
  name     = "team04-prod"
  hub_name = "${local.name}-wg-hub"

  # 다섯 태그는 여기서만 관리한다. 개별 리소스의 tags에는 Name과 Component만 적는다.
  tags = {
    Team        = var.team_tag
    Project     = "omwomeok"
    Environment = "prod"
    ManagedBy   = "terraform"
    Owner       = var.owner_student_id
  }

  component = "hybrid"
}
