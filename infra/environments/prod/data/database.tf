locals {
  database_name     = "omwomeok"
  database_app_user = "omwomeok"
}

data "aws_vpc" "database" {
  tags = {
    Name = "${local.name}-vpc"
    Team = local.tags.Team
  }
}

data "aws_subnet" "database" {
  for_each = toset(["a", "c"])
  vpc_id   = data.aws_vpc.database.id
  tags = {
    Name = "${local.name}-private-data-${each.key}"
    Team = local.tags.Team
  }
}

data "aws_security_group" "database_clients" {
  for_each = toset(["app-sg", "admin-ec2-sg"])
  vpc_id   = data.aws_vpc.database.id
  name     = "${local.name}-${each.key}"
}

resource "aws_db_subnet_group" "this" {
  name       = "${local.name}-db"
  subnet_ids = [for subnet in data.aws_subnet.database : subnet.id]
  tags       = { Name = "${local.name}-db", Component = local.component }
}

resource "aws_security_group" "database" {
  name        = "${local.name}-db-sg"
  description = "Private MySQL access for Team 04"
  vpc_id      = data.aws_vpc.database.id
  tags        = { Name = "${local.name}-db-sg", Component = local.component }
}

resource "aws_vpc_security_group_ingress_rule" "database_aws" {
  for_each                     = data.aws_security_group.database_clients
  security_group_id            = aws_security_group.database.id
  referenced_security_group_id = each.value.id
  ip_protocol                  = "tcp"
  from_port                    = 3306
  to_port                      = 3306
  description                  = "MySQL from Team 04 ${each.key}"
  tags                         = { Name = "${local.name}-db-from-${each.key}", Component = local.component }
}

resource "aws_vpc_security_group_ingress_rule" "database_onprem" {
  security_group_id = aws_security_group.database.id
  cidr_ipv4         = "192.168.200.0/24"
  ip_protocol       = "tcp"
  from_port         = 3306
  to_port           = 3306
  description       = "MySQL from the on-premises WireGuard network"
  tags              = { Name = "${local.name}-db-from-onprem", Component = local.component }
}

resource "aws_db_instance" "this" {
  identifier                  = "${local.name}-db"
  engine                      = "mysql"
  engine_version              = "8.4.13"
  instance_class              = "db.t4g.micro"
  allocated_storage           = 20
  storage_type                = "gp3"
  storage_encrypted           = true
  db_name                     = local.database_name
  username                    = "omwomeok_admin"
  manage_master_user_password = true
  db_subnet_group_name        = aws_db_subnet_group.this.name
  vpc_security_group_ids      = [aws_security_group.database.id]
  publicly_accessible         = false
  multi_az                    = false
  backup_retention_period     = 1
  copy_tags_to_snapshot       = true
  skip_final_snapshot         = false
  final_snapshot_identifier   = "${local.name}-db-final"
  tags                        = { Name = "${local.name}-db", Component = local.component }
}

# RDS 관리자 비밀번호와 별개인 앱 사용자 자격 증명이다.
ephemeral "aws_secretsmanager_random_password" "database_app" {
  password_length     = 40
  exclude_punctuation = true
}

resource "aws_secretsmanager_secret" "database_app" {
  name        = "team04/prod/db"
  description = "Schema-scoped MySQL credentials for the omwomeok API"
  tags        = { Name = "team04/prod/db", Component = local.component }
}

resource "aws_secretsmanager_secret_version" "database_app" {
  secret_id = aws_secretsmanager_secret.database_app.id
  secret_string_wo = jsonencode({
    username = local.database_app_user
    password = ephemeral.aws_secretsmanager_random_password.database_app.random_password
  })
  secret_string_wo_version = 1
}

resource "aws_secretsmanager_secret" "application" {
  name        = "team04/prod/omwomeok-api"
  description = "Shared runtime connection settings for the omwomeok API"
  tags        = { Name = "team04/prod/omwomeok-api", Component = local.component }
}

resource "aws_secretsmanager_secret_version" "application" {
  secret_id = aws_secretsmanager_secret.application.id
  secret_string = jsonencode({
    DB_URL = "jdbc:mysql://${aws_db_instance.this.endpoint}/${local.database_name}?sslMode=REQUIRED"
  })
}
