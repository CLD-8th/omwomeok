provider "aws" {
  region              = "ap-northeast-2"
  allowed_account_ids = [var.aws_account_id]

  default_tags {
    tags = {
      Team        = "34"
      Project     = "omwomeok"
      Environment = "prod"
      Owner       = "<owner_id>"
      ManagedBy   = "terraform"
    }
  }
}

locals {
  name = "team04-prod"
  subnets = {
    a = {
      az          = "ap-northeast-2a"
      public_cidr = "10.214.1.0/24"
      app_cidr    = "10.214.16.0/20"
      data_cidr   = "10.214.64.0/24"
    }
    c = {
      az          = "ap-northeast-2c"
      public_cidr = "10.214.2.0/24"
      app_cidr    = "10.214.32.0/20"
      data_cidr   = "10.214.65.0/24"
    }
  }
}
