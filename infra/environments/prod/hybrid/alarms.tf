# 전환 경보 (ADR-005 · ADR-011) — 모두 SNS team04-prod-switch 로 보낸다
#   이름은 전부 team04-prod-onprem- 으로 시작한다. 루트 README 의 밤 절차가
#   이 접두사로 경보 동작을 끄고 켠다 (disable-alarm-actions / enable-alarm-actions).
#
# | 경보                                | 조건                                    | Lambda 동작        |
# |-------------------------------------|-----------------------------------------|--------------------|
# | team04-prod-onprem-down             | 대상 그룹 A 정상 대상 0 이 1분          | 0:100 전환         |
# | team04-prod-onprem-pending          | Pending Pod 1개 이상이 1분              | 0:100 전환 (선제)  |
# | team04-prod-onprem-slow             | 대상 그룹 A 응답 시간 p90 이 기준 초과  | 알림 전용 (변수로 전환 가능) |
# | team04-prod-onprem-pending-missing  | Pending 지표가 3분 동안 안 들어옴       | 알림 전용          |

locals {
  switch_alarm_actions = [aws_sns_topic.switch.arn]

  # ALB 지표의 차원 (ARN 끝부분)
  onprem_tg_dimensions = {
    TargetGroup  = aws_lb_target_group.onprem.arn_suffix
    LoadBalancer = aws_lb.this.arn_suffix
  }
}

# ── 조건 ①: 온프레미스 다운 · 터널 끊김 ──────────────
# Health check 15초 × 2 로 대상이 빠지고, 1분 내내 정상 대상이 0 이면(Maximum < 1) ALARM.
# Node 하나만 멈추면 ALB 가 그 대상만 빼므로 울리지 않는다.

resource "aws_cloudwatch_metric_alarm" "onprem_down" {
  alarm_name        = "${local.name}-onprem-down"
  alarm_description = "On-prem target group healthy hosts = 0 for 60s (EKS failover trigger)"

  namespace   = "AWS/ApplicationELB"
  metric_name = "HealthyHostCount"
  dimensions  = local.onprem_tg_dimensions
  statistic   = "Maximum"
  period      = 60

  comparison_operator = "LessThanThreshold"
  threshold           = 1
  evaluation_periods  = 1
  datapoints_to_alarm = 1

  # ALB 는 대상 그룹이 리스너에 붙어 있는 동안 이 지표를 계속 보낸다.
  # 지표가 비는 경우는 드물고, 그때는 상태를 바꾸지 않는다.
  treat_missing_data = "missing"

  alarm_actions = local.switch_alarm_actions
  ok_actions    = local.switch_alarm_actions

  tags = { Name = "${local.name}-onprem-down", Component = local.component }
}

# ── 조건 ②: 온프레미스 Pending Pod ───────────────────
# 온프레미스에서 team04-onprem-app 사용자로 PutMetricData 를 보낸다.
#   네임스페이스 team04/onprem · 지표 PendingPods · 차원(Dimensions) 없음
#   차원을 붙여 보내면 이 경보와 다른 지표가 되어 경보가 울리지 않는다.
# 1분 동안 Pending Pod 가 계속 1개 이상이면(Minimum >= 1) ALARM — 잠깐 생겼다 사라지는 Pending 은 무시한다.

resource "aws_cloudwatch_metric_alarm" "onprem_pending" {
  alarm_name        = "${local.name}-onprem-pending"
  alarm_description = "On-prem Pending Pods >= 1 for 60s (EKS failover trigger)"

  namespace   = "team04/onprem"
  metric_name = "PendingPods"
  statistic   = "Minimum"
  period      = 60

  comparison_operator = "GreaterThanOrEqualToThreshold"
  threshold           = 1
  evaluation_periods  = 1
  datapoints_to_alarm = 1

  # 지표가 안 들어오면(온프레미스 · 허브를 꺼둔 밤 시간) 상태를 바꾸지 않는다.
  # 지표가 끊긴 것은 onprem_pending_missing 이, 온프레미스 전체 장애는 onprem_down 이 잡는다.
  treat_missing_data = "missing"

  alarm_actions = local.switch_alarm_actions
  ok_actions    = local.switch_alarm_actions

  tags = { Name = "${local.name}-onprem-pending", Component = local.component }
}

# ── 느림 (12/04 피드백: 응답 시간 경보) ─────────────
# 3분 중 2분 동안 p90 응답 시간이 기준을 넘으면 ALARM. 기본은 알림만 (enable_slow_switch).

resource "aws_cloudwatch_metric_alarm" "onprem_slow" {
  alarm_name        = "${local.name}-onprem-slow"
  alarm_description = "On-prem target response time p90 > ${var.slow_threshold_seconds}s in 2 of 3 minutes"

  namespace          = "AWS/ApplicationELB"
  metric_name        = "TargetResponseTime"
  dimensions         = local.onprem_tg_dimensions
  extended_statistic = "p90"
  period             = 60

  comparison_operator = "GreaterThanThreshold"
  threshold           = var.slow_threshold_seconds
  evaluation_periods  = 3
  datapoints_to_alarm = 2

  # 요청이 없으면 지표도 없다 — 느린 것이 아니므로 정상으로 본다.
  treat_missing_data = "notBreaching"

  alarm_actions = local.switch_alarm_actions
  ok_actions    = local.switch_alarm_actions

  tags = { Name = "${local.name}-onprem-slow", Component = local.component }
}

# ── Pending 지표 끊김 (12/04 피드백: 자가 보고의 위험) ─
# pending-reporter 가 죽거나 키가 막히면 Pending 경보가 영영 울리지 않는다.
# 3분 동안 지표가 한 건도 안 들어오면 ALARM — 알림 전용 (전환하지 않음).

resource "aws_cloudwatch_metric_alarm" "onprem_pending_missing" {
  alarm_name        = "${local.name}-onprem-pending-missing"
  alarm_description = "No PendingPods datapoints for 3 minutes (pending-reporter down, notify only)"

  namespace   = "team04/onprem"
  metric_name = "PendingPods"
  statistic   = "SampleCount"
  period      = 60

  comparison_operator = "LessThanThreshold"
  threshold           = 1
  evaluation_periods  = 3
  datapoints_to_alarm = 3

  treat_missing_data = "breaching"

  alarm_actions = local.switch_alarm_actions
  ok_actions    = local.switch_alarm_actions

  tags = { Name = "${local.name}-onprem-pending-missing", Component = local.component }
}
