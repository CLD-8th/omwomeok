# 허브 ENI 의 VPC Flow Logs (ADR-006) — enable_flow_logs = true 일 때만
# 공인 IP 가 기록되므로 로그 화면을 캡처 · 공유하지 않는다.

resource "aws_cloudwatch_log_group" "hub_flow" {
  count             = var.enable_flow_logs ? 1 : 0
  name              = "/team04/prod/wg-hub-flow-logs"
  retention_in_days = 7
  tags              = { Name = "${local.hub_name}-flow-logs", Component = local.component }
}

data "aws_iam_policy_document" "flow_logs_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["vpc-flow-logs.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "flow_logs" {
  count                = var.enable_flow_logs ? 1 : 0
  name                 = "${local.name}-flowlogs-wg-hub"
  assume_role_policy   = data.aws_iam_policy_document.flow_logs_trust.json
  permissions_boundary = var.permissions_boundary_arn
  tags                 = { Name = "${local.name}-flowlogs-wg-hub", Component = local.component }
}

data "aws_iam_policy_document" "flow_logs_write" {
  count = var.enable_flow_logs ? 1 : 0

  statement {
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogStreams"]
    resources = ["${aws_cloudwatch_log_group.hub_flow[0].arn}:*"]
  }
}

resource "aws_iam_role_policy" "flow_logs" {
  count  = var.enable_flow_logs ? 1 : 0
  name   = "${local.name}-flowlogs-wg-hub-write-logs"
  role   = aws_iam_role.flow_logs[0].id
  policy = data.aws_iam_policy_document.flow_logs_write[0].json
}

resource "aws_flow_log" "hub" {
  count                = var.enable_flow_logs ? 1 : 0
  eni_id               = aws_instance.hub.primary_network_interface_id
  traffic_type         = "ALL"
  log_destination_type = "cloud-watch-logs"
  log_destination      = aws_cloudwatch_log_group.hub_flow[0].arn
  iam_role_arn         = aws_iam_role.flow_logs[0].arn
  tags                 = { Name = "${local.hub_name}-flow-log", Component = local.component }
}
