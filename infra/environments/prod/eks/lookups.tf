# network·data 루트의 state 파일을 직접 읽지 않고(terraform_remote_state 금지),
# 이름·태그로 AWS에서 실제 리소스를 조회한다. 이름 규칙은 network/data 루트와 같다.

data "aws_vpc" "this" {
  cidr_block = "10.214.0.0/16"
  tags = {
    Name = "${local.name}-vpc"
    Team = local.tags.Team
  }
}

# 순서가 중요하다: 2a -> 2c (manager EC2는 [0]=2a에 둔다)
data "aws_subnet" "private" {
  for_each = toset(["a", "c"])
  vpc_id   = data.aws_vpc.this.id
  tags = {
    Name = "${local.name}-private-app-${each.key}"
    Team = local.tags.Team
  }
}

data "aws_security_group" "app" {
  vpc_id = data.aws_vpc.this.id
  name   = "${local.name}-app-sg"
  tags   = { Team = local.tags.Team }
}

# 비밀 값이 아니라 ARN(주소)만 읽는다.
data "aws_secretsmanager_secret" "app_data" {
  for_each = var.enable_app_data_access ? toset(["db", "omwomeok-api", "jwt-signing-key"]) : toset([])
  name     = "team04/prod/${each.key}"
}

locals {
  network = {
    vpc_id                = data.aws_vpc.this.id
    private_subnet_ids    = [data.aws_subnet.private["a"].id, data.aws_subnet.private["c"].id]
    app_security_group_id = data.aws_security_group.app.id
  }
}
