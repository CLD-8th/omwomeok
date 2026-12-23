# network 루트의 state 파일을 직접 읽지 않고(terraform_remote_state 금지, eks 루트와 같음),
# 이름 · 태그로 AWS 에서 실제 리소스를 조회한다. 이름 규칙은 network 루트와 같다.

data "aws_vpc" "this" {
  cidr_block = "10.214.0.0/16"
  tags = {
    Name = "${local.name}-vpc"
    Team = local.tags.Team
  }
}

# 허브는 public-a 에 둔다
data "aws_subnet" "public_a" {
  vpc_id = data.aws_vpc.this.id
  tags = {
    Name = "${local.name}-public-a"
    Team = local.tags.Team
  }
}

data "aws_route_table" "tunnel" {
  for_each = toset(var.tunnel_route_table_names)
  vpc_id   = data.aws_vpc.this.id
  tags = {
    Name = each.value
    Team = local.tags.Team
  }
}

# ALB 는 public-a · public-c 두 곳 (ALB 는 AZ 2개 이상 필요)
data "aws_subnet" "public_c" {
  vpc_id = data.aws_vpc.this.id
  tags = {
    Name = "${local.name}-public-c"
    Team = local.tags.Team
  }
}

# EKS Node · Pod 의 SG (network 루트) — ALB → Pod 8080 나가는 규칙의 상대
data "aws_security_group" "app" {
  vpc_id = data.aws_vpc.this.id
  name   = "${local.name}-app-sg"
  tags   = { Team = local.tags.Team }
}

# network 루트 적용 전에는 검색 결과가 비어 있다.
data "aws_route_tables" "private_data" {
  vpc_id = data.aws_vpc.this.id
  tags = {
    Name = "${local.name}-private-data-rt"
    Team = local.tags.Team
  }
}

# Ubuntu 24.04 — 온프레미스 VM 과 같은 OS · SSM Agent 기본 포함 · AMI ID 를 코드에 적지 않음
data "aws_ssm_parameter" "hub_ami" {
  name = "/aws/service/canonical/ubuntu/server/24.04/stable/current/amd64/hvm/ebs-gp3/ami-id"
}

# 관리용 EC2 (eks 루트) — 터널 너머 온프레미스 Node 점검용 (ping · NodePort)
data "aws_security_group" "admin_ec2" {
  vpc_id = data.aws_vpc.this.id
  name   = "${local.name}-admin-ec2-sg"
}
