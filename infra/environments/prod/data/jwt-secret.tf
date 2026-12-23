# ADR-009: 두 클러스터가 같은 HS256 서명 키를 사용한다.
ephemeral "aws_secretsmanager_random_password" "jwt_signing_key" {
  password_length     = 64
  exclude_punctuation = true
}

resource "aws_secretsmanager_secret" "jwt_signing_key" {
  name        = "team04/prod/jwt-signing-key"
  description = "Shared JWT signing key for the omwomeok API on EKS and on-premises"
  tags        = { Name = "team04/prod/jwt-signing-key", Component = local.component }
}

resource "aws_secretsmanager_secret_version" "jwt_signing_key" {
  secret_id                = aws_secretsmanager_secret.jwt_signing_key.id
  secret_string_wo         = ephemeral.aws_secretsmanager_random_password.jwt_signing_key.random_password
  secret_string_wo_version = 1
}
