data "aws_ssm_parameter" "manager_ami" {
  name = "/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-x86_64"
}

resource "aws_security_group" "manager" {
  name        = "${local.name}-admin-ec2-sg"
  description = "Session Manager only; no inbound SSH"
  vpc_id      = local.network.vpc_id
  tags        = { Name = "${local.name}-admin-ec2-sg" }
}

resource "aws_vpc_security_group_egress_rule" "manager" {
  security_group_id = aws_security_group.manager.id
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_ingress_rule" "manager_to_api" {
  security_group_id            = aws_eks_cluster.this.vpc_config[0].cluster_security_group_id
  referenced_security_group_id = aws_security_group.manager.id
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  description                  = "Private Kubernetes API from manager"
}

resource "aws_iam_role" "manager" {
  name                 = "${local.name}-admin-ec2"
  assume_role_policy   = data.aws_iam_policy_document.ec2_trust.json
  permissions_boundary = var.permissions_boundary_arn
}

resource "aws_iam_role_policy_attachment" "manager_ssm" {
  role       = aws_iam_role.manager.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

data "aws_iam_policy_document" "manager_eks" {
  statement {
    actions   = ["eks:DescribeCluster"]
    resources = [aws_eks_cluster.this.arn]
  }
}

resource "aws_iam_role_policy" "manager_eks" {
  name   = "${local.name}-admin-ec2-eks-describe"
  role   = aws_iam_role.manager.id
  policy = data.aws_iam_policy_document.manager_eks.json
}

resource "aws_iam_instance_profile" "manager" {
  name = "${local.name}-admin-ec2"
  role = aws_iam_role.manager.name
}

resource "aws_instance" "manager" {
  ami = nonsensitive(data.aws_ssm_parameter.manager_ami.value)
  # self-hosted runner 를 함께 돌림 (Actions 예산 초과 대비, 12/10) : Gradle 테스트 + 테스트용 DB 컨테이너 + docker build 가 1GiB 로는 모자람
  instance_type               = "t3.medium"
  subnet_id                   = local.network.private_subnet_ids[0]
  associate_public_ip_address = false
  vpc_security_group_ids      = [aws_security_group.manager.id]
  iam_instance_profile        = aws_iam_instance_profile.manager.name
  user_data_replace_on_change = true
  user_data                   = file("${path.module}/manager-user-data.sh")

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
  }

  root_block_device {
    # runner 의 Docker 이미지 · 빌드 캐시 · Gradle 캐시 자리 (정리 후에도 남은 용량 4.2G < 안내 기준 10G · 강사 승인, 12/10)
    volume_size           = 30
    volume_type           = "gp3"
    encrypted             = true
    delete_on_termination = true
    tags                  = merge(local.tags, { Name = "${local.name}-admin-ec2" })
  }

  tags       = { Name = "${local.name}-admin-ec2" }
  depends_on = [aws_iam_role_policy_attachment.manager_ssm]

  # 최신 AMI 발표나 user-data 수정 때문에 관리용 EC2가 삭제·재생성되지 않게 한다.
  # 새 AMI·스크립트를 반영하려면 terraform apply -replace=aws_instance.manager 로 명시적으로 교체한다.
  lifecycle {
    ignore_changes = [ami, user_data]
  }
}
