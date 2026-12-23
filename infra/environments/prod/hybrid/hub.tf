# 허브 EC2 (VPN 게이트웨이) — team04-prod-wg-hub (ADR-006)
# 팀당 하나. 매일 삭제하지 않고 "중지"한다 (삭제하면 허브 키가 바뀌어 모든 Peer 를 다시 맞춰야 함).

# ── Security Group: 인터넷에는 WireGuard UDP 하나만 ──────

resource "aws_security_group" "hub" {
  name        = "${local.hub_name}-sg"
  description = "WireGuard hub - UDP listen port only, no SSH (Session Manager)"
  vpc_id      = data.aws_vpc.this.id
  tags        = { Name = "${local.hub_name}-sg", Component = local.component }
}

# 집 공유기의 공인 IP 는 바뀌므로 출발지를 고정할 수 없다. 키가 없으면 응답하지 않는 것이 WireGuard 의 방어.
resource "aws_vpc_security_group_ingress_rule" "hub_wireguard" {
  security_group_id = aws_security_group.hub.id
  ip_protocol       = "udp"
  from_port         = var.wg_listen_port
  to_port           = var.wg_listen_port
  cidr_ipv4         = "0.0.0.0/0"
  description       = "WireGuard from on-prem VMs"
  tags              = { Name = "${local.hub_name}-wireguard", Component = local.component }
}

# ALB SG → 30080 허용은 alb.tf 의 hub_from_alb (ADR-011).

# 허브는 VPC → 터널로 가는 패킷을 전달한다. 전달되는 패킷도 허브 ENI 의 SG 를 지나므로
# VPC 쪽에서 먼저 시작하는 연결은 여기서 허용해야 한다 (응답은 SG 가 상태를 기억해 자동 허용).
# 지금은 관리용 EC2 의 점검(ping · NodePort)만 연다.
resource "aws_vpc_security_group_ingress_rule" "hub_from_admin_icmp" {
  security_group_id            = aws_security_group.hub.id
  ip_protocol                  = "icmp"
  from_port                    = -1
  to_port                      = -1
  referenced_security_group_id = data.aws_security_group.admin_ec2.id
  description                  = "Ping on-prem nodes from admin EC2 (forwarded)"
  tags                         = { Name = "${local.hub_name}-admin-icmp", Component = local.component }
}

resource "aws_vpc_security_group_ingress_rule" "hub_from_admin_nodeport" {
  security_group_id            = aws_security_group.hub.id
  ip_protocol                  = "tcp"
  from_port                    = 30080
  to_port                      = 30080
  referenced_security_group_id = data.aws_security_group.admin_ec2.id
  description                  = "NodePort 30080 on on-prem nodes from admin EC2 (forwarded)"
  tags                         = { Name = "${local.hub_name}-admin-nodeport", Component = local.component }
}

resource "aws_vpc_security_group_egress_rule" "hub_all" {
  security_group_id = aws_security_group.hub.id
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
  description       = "Forwarded tunnel traffic to VPC, SSM, packages"
  tags              = { Name = "${local.hub_name}-egress", Component = local.component }
}

# ── IAM: Session Manager 만 ─────────────────────────

data "aws_iam_policy_document" "ec2_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "hub" {
  name                 = local.hub_name # team04-prod-wg-hub
  assume_role_policy   = data.aws_iam_policy_document.ec2_trust.json
  permissions_boundary = var.permissions_boundary_arn
  tags                 = { Name = local.hub_name, Component = local.component }
}

resource "aws_iam_role_policy_attachment" "hub_ssm" {
  role       = aws_iam_role.hub.name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

# 인스턴스 프로파일 이름은 역할과 같게 (룰북)
resource "aws_iam_instance_profile" "hub" {
  name = local.hub_name
  role = aws_iam_role.hub.name
  tags = { Name = local.hub_name, Component = local.component }
}

# ── 인스턴스 ─────────────────────────────────────

resource "aws_instance" "hub" {
  ami                    = nonsensitive(data.aws_ssm_parameter.hub_ami.value)
  instance_type          = var.hub_instance_type
  subnet_id              = data.aws_subnet.public_a.id
  vpc_security_group_ids = [aws_security_group.hub.id]
  iam_instance_profile   = aws_iam_instance_profile.hub.name

  # public 서브넷은 공인 IP 자동 할당이 꺼져 있다. 부팅 직후 apt 설치를 위해 켜 두고,
  # 아래 EIP 가 붙으면 그 주소로 바뀐다.
  associate_public_ip_address = true

  # 자기 주소가 아닌 패킷(ALB → 192.168.200.x, 터널 → RDS)을 전달하려면 꺼야 한다.
  source_dest_check = false

  # wireguard 설치 · ip_forward · 허브 키 생성(키는 이 인스턴스 밖으로 나가지 않음) · wg0 기동
  user_data = templatefile("${path.module}/hub-user-data.sh", {
    hub_tunnel_address = "${cidrhost(var.tunnel_cidr, 1)}/${split("/", var.tunnel_cidr)[1]}"
    listen_port        = var.wg_listen_port
  })

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required" # IMDSv2
    http_put_response_hop_limit = 1
  }

  root_block_device {
    volume_size           = 8
    volume_type           = "gp3"
    encrypted             = true
    delete_on_termination = true
    tags                  = merge(local.tags, { Name = local.hub_name, Component = local.component })
  }

  tags       = { Name = local.hub_name, Component = local.component }
  depends_on = [aws_iam_role_policy_attachment.hub_ssm]

  # 새 AMI 나 user-data 수정 때문에 허브가 재생성되면 허브 키가 바뀌어 모든 Peer 를 다시 맞춰야 한다.
  # 꼭 교체해야 하면 terraform apply -replace=aws_instance.hub 로 명시적으로 교체하고 Peer 를 다시 등록한다.
  lifecycle {
    ignore_changes = [ami, user_data]
  }
}

# 고정 공인 IP — VM 의 Endpoint 가 이 주소를 쓴다. output 으로 내보내지 않는다 (룰북).
# 허브를 중지해도 EIP 는 유지되고 요금이 나온다.
resource "aws_eip" "hub" {
  domain   = "vpc"
  instance = aws_instance.hub.id
  tags     = { Name = "${local.hub_name}-eip", Component = local.component }
}
