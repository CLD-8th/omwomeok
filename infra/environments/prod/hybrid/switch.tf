# 전환: 경보 → SNS → Lambda → ALB 가중치 (ADR-005 · ADR-011)
#   SNS 주제 · Lambda   team04-prod-switch
#   IAM 역할            team04-prod-lambda-switch (+ <permissions_boundary>)
# Lambda 는 리스너 규칙(Priority 100) 하나의 가중치만 바꾼다. 자동 복귀는 하지 않는다 (12/04 피드백).

locals {
  switch_name = "${local.name}-switch"

  # 이 경보가 ALARM 이 되면 0:100 으로 전환한다. 나머지 경보는 알림 전용.
  switch_alarm_names = compact([
    aws_cloudwatch_metric_alarm.onprem_down.alarm_name,
    aws_cloudwatch_metric_alarm.onprem_pending.alarm_name,
    var.enable_slow_switch ? aws_cloudwatch_metric_alarm.onprem_slow.alarm_name : "",
  ])
}

# ── SNS ──────────────────────────────────────────────

resource "aws_sns_topic" "switch" {
  name = local.switch_name
  tags = { Name = local.switch_name, Component = local.component }
}

# ── IAM ──────────────────────────────────────────────

data "aws_iam_policy_document" "lambda_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "lambda_switch" {
  name                 = "${local.name}-lambda-switch"
  assume_role_policy   = data.aws_iam_policy_document.lambda_trust.json
  permissions_boundary = var.permissions_boundary_arn
  tags                 = { Name = "${local.name}-lambda-switch", Component = local.component }
}

data "aws_iam_policy_document" "lambda_switch" {
  # 가중치 규칙 하나만 바꿀 수 있다
  statement {
    sid       = "ModifyWeightRule"
    actions   = ["elasticloadbalancing:ModifyRule"]
    resources = [aws_lb_listener_rule.app.arn]
  }

  # Describe 는 리소스 단위 제한을 지원하지 않는다
  # DescribeAlarms: 재시도로 다시 불렸을 때 경보가 아직 ALARM 인지 확인
  statement {
    sid = "ReadRuleHealthAlarm"
    actions = [
      "elasticloadbalancing:DescribeRules",
      "elasticloadbalancing:DescribeTargetHealth",
      "cloudwatch:DescribeAlarms",
    ]
    resources = ["*"]
  }

  statement {
    sid       = "WriteOwnLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.switch.arn}:*"]
  }

  # Slack Webhook 비밀값 하나만 읽는다 (기본 키 aws/secretsmanager 라 KMS 권한은 따로 필요 없음)
  statement {
    sid       = "ReadSlackWebhook"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.slack_webhook.arn]
  }
}

# ── Slack Webhook (ADR-009 · 12/15 회의) ─────────────

# 상자만 만든다. 값(Webhook 주소)은 사람이 직접 넣는다 (README 8번) → 저장소 · state 에 주소가 남지 않음
resource "aws_secretsmanager_secret" "slack_webhook" {
  name        = "team04/prod/slack-webhook"
  description = "Slack Incoming Webhook URL for switch alarm notifications"
  tags        = { Name = "team04/prod/slack-webhook", Component = local.component }
}

resource "aws_iam_role_policy" "lambda_switch" {
  name   = "${local.name}-lambda-switch-modify-rule"
  role   = aws_iam_role.lambda_switch.id
  policy = data.aws_iam_policy_document.lambda_switch.json
}

# ── Lambda ───────────────────────────────────────────

# 로그 그룹을 먼저 만들어 보존 기간을 정한다 (Lambda 가 만들면 무기한 보존)
resource "aws_cloudwatch_log_group" "switch" {
  name              = "/aws/lambda/${local.switch_name}"
  retention_in_days = 14
  tags              = { Name = local.switch_name, Component = local.component }
}

data "archive_file" "switch" {
  type        = "zip"
  source_file = "${path.module}/lambda/switch/index.py"
  output_path = "${path.module}/.build/switch.zip"
}

resource "aws_lambda_function" "switch" {
  function_name    = local.switch_name
  description      = "ALB weight switch on-prem:EKS 100:0 -> 0:100 (ADR-005/011, no auto return)"
  role             = aws_iam_role.lambda_switch.arn
  runtime          = "python3.13"
  handler          = "index.handler"
  filename         = data.archive_file.switch.output_path
  source_code_hash = data.archive_file.switch.output_base64sha256
  timeout          = 30
  memory_size      = 128

  environment {
    variables = {
      RULE_ARN      = aws_lb_listener_rule.app.arn
      ONPREM_TG_ARN = aws_lb_target_group.onprem.arn
      EKS_TG_ARN    = aws_lb_target_group.eks.arn
      SWITCH_ALARMS = join(",", local.switch_alarm_names)
      # 주소가 아니라 비밀값 이름만 넘긴다
      SLACK_WEBHOOK_SECRET = aws_secretsmanager_secret.slack_webhook.name
    }
  }

  tags = { Name = local.switch_name, Component = local.component }

  depends_on = [aws_iam_role_policy.lambda_switch, aws_cloudwatch_log_group.switch]
}

# SNS 가 부르는 것은 비동기 호출이다. 함수가 실패로 끝나면(EKS 정상 대상 없음으로 전환을 건너뜀)
# Lambda 가 약 1분 · 2분 뒤 두 번 더 부른다. 경보는 ALARM 이 유지되는 동안 다시 알리지 않으므로
# 이 재시도가 "EKS 가 조금 늦게 살아난 경우"를 잡는다. 그래도 안 되면 README 8번의 수동 failover.
resource "aws_lambda_function_event_invoke_config" "switch" {
  function_name                = aws_lambda_function.switch.function_name
  maximum_retry_attempts       = 2
  maximum_event_age_in_seconds = 600
}

# ── SNS → Lambda ─────────────────────────────────────

resource "aws_lambda_permission" "sns" {
  statement_id  = "AllowSnsInvoke"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.switch.function_name
  principal     = "sns.amazonaws.com"
  source_arn    = aws_sns_topic.switch.arn
}

resource "aws_sns_topic_subscription" "switch_lambda" {
  topic_arn = aws_sns_topic.switch.arn
  protocol  = "lambda"
  endpoint  = aws_lambda_function.switch.arn

  depends_on = [aws_lambda_permission.sns]
}
