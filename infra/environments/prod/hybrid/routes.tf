# 터널 대역(192.168.200.0/24) → 허브 ENI
# network 루트가 경로를 별도 리소스(aws_route)로 관리하므로 여기서 추가해도 덮어쓰지 않는다.
# 경로 표 (특강): ALB → Node 의 응답 · 관리용 EC2 → Node · (DB 서브넷 추가 후) RDS → 온프레미스 Pod 의 응답

locals {
  tunnel_route_table_ids = merge(
    { for name, table in data.aws_route_table.tunnel : name => table.id },
    { for id in data.aws_route_tables.private_data.ids : "${local.name}-private-data-rt" => id }
  )
}

resource "aws_route" "tunnel" {
  for_each               = local.tunnel_route_table_ids
  route_table_id         = each.value
  destination_cidr_block = var.tunnel_cidr
  network_interface_id   = aws_instance.hub.primary_network_interface_id
}
