"""전환 Lambda (ADR-005 · ADR-011)

ALB 리스너 규칙(Priority 100)의 가중치를 바꾼다. 가중치의 주인은 이 함수 하나다.

부르는 길
  1) SNS(team04-prod-switch) ← CloudWatch 경보
     - SWITCH_ALARMS 에 든 경보가 ALARM 이 되면 100:0 → 0:100 (온프레미스 : EKS)
     - 그 밖의 경보(느림 · 지표 끊김)는 기록만 남긴다 (알림 전용)
     - OK 로 돌아와도 자동 복귀하지 않는다 (12/04 피드백: 무인 복귀 금지)
     - EKS 에 정상 대상이 없어 건너뛰면 실패로 끝내 Lambda 비동기 재시도(2회)를 받는다.
       재시도 때 경보가 이미 풀렸으면 전환하지 않는다.
  2) 직접 실행 (aws lambda invoke)
     - {"action": "status"}   현재 가중치 · 두 대상 그룹의 정상 대상 수
     - {"action": "failover"} 손으로 0:100 (전환 연습)
     - {"action": "return"}   100:0 복귀. 온프레미스 정상 대상이 1개 이상일 때만
     - {"action": "notify_test"} Slack 으로 시험 메시지 한 줄 (가중치는 안 건드림)

전환 시간 측정용으로 경보 상태가 바뀐 시각 · 함수가 받은 시각 · 가중치를 바꾼 시각을
한 줄 JSON 으로 남긴다 (CloudWatch Logs /aws/lambda/team04-prod-switch).

Slack 알림 (ADR-005 12/08 · 12/15 회의: Chatbot 은 계정 권한 경계로 불가 → Webhook)
  같은 기록을 Slack 에도 한 줄로 보낸다. Webhook 주소는 Secrets Manager(team04/prod/slack-webhook)에
  사람이 직접 넣고, 여기에는 이름만 받는다. 값이 없거나 보내기에 실패해도 전환은 계속한다.
"""

import json
import logging
import os
import urllib.request
from datetime import datetime, timezone

import boto3

log = logging.getLogger()
log.setLevel(logging.INFO)

elbv2 = boto3.client("elbv2")
cloudwatch = boto3.client("cloudwatch")

RULE_ARN = os.environ["RULE_ARN"]
ONPREM_TG_ARN = os.environ["ONPREM_TG_ARN"]
EKS_TG_ARN = os.environ["EKS_TG_ARN"]
SWITCH_ALARMS = {n for n in os.environ.get("SWITCH_ALARMS", "").split(",") if n}
SLACK_SECRET = os.environ.get("SLACK_WEBHOOK_SECRET", "")

_webhook = None  # 한 번 읽으면 같은 실행 환경 안에서 다시 쓴다

NORMAL = (100, 0)    # 온프레미스 : EKS
FAILOVER = (0, 100)


def _now():
    return datetime.now(timezone.utc)


def _iso(t):
    return t.isoformat(timespec="milliseconds") if t else None


def _parse_alarm_time(s):
    # 경보 메시지 형식: 2026-12-08T03:21:05.123+0000
    try:
        return datetime.strptime(s, "%Y-%m-%dT%H:%M:%S.%f%z")
    except (TypeError, ValueError):
        return None


def _slack_text(r):
    ev, alarm = r.get("event"), r.get("alarm")
    t = r.get("target") or {}
    w = f"{t.get('onprem')} : {t.get('eks')}"
    if ev == "switch":
        res = r.get("result")
        if res == "switched":
            if r.get("reason") == "manual_return":
                return f":white_check_mark: [복귀] 온프레미스 : EKS = {w} (손으로 복귀)"
            sec = r.get("alarm_to_switch_seconds")
            why = f"경보 {alarm} → {sec}초 만에" if alarm else "손으로"
            return (f":rotating_light: [전환] 온프레미스 : EKS = {w} ({why} EKS 로 넘김)\n"
                    "자동 복귀 없음 · 온프레미스 healthy 확인 뒤 return 으로 복귀")
        if res == "skipped_no_healthy_target":
            return (f":x: [전환 못 함] EKS 정상 대상 0개 · {alarm or '손으로'} → 재시도 (최대 2회)\n"
                    "계속 안 되면 EKS 살린 뒤 README 8번 수동 failover")
        if res == "already":
            return f":information_source: [경보] {alarm or '손으로 요청'} · 이미 {w} 라 그대로 둠"
    if ev == "alarm_notify_only":
        return f":warning: [경보] {alarm} ALARM (알림 전용 · 전환 안 함)"
    if ev == "alarm_ignored":
        return f":large_green_circle: [경보] {alarm} → {r.get('state')} · 자동 복귀 없음 (가중치는 그대로)"
    if ev == "alarm_cleared":
        return f":information_source: [경보] {alarm} 이미 {r.get('state')} 로 풀려서 전환 안 함 (재시도)"
    if ev == "bad_message":
        return ":x: [오류] SNS 메시지를 읽지 못함 · 로그 확인"
    if ev == "notify_test":
        return ":wave: [시험] 전환 Lambda → Slack 연결 확인"
    return None


def _notify(record):
    global _webhook
    text = _slack_text(record)
    if not (text and SLACK_SECRET):
        return
    try:
        if _webhook is None:
            sm = boto3.client("secretsmanager")
            _webhook = sm.get_secret_value(SecretId=SLACK_SECRET)["SecretString"].strip()
        req = urllib.request.Request(
            _webhook, data=json.dumps({"text": text}).encode(),
            headers={"Content-Type": "application/json"},
        )
        urllib.request.urlopen(req, timeout=3).read()
    except Exception as e:  # 알림 실패로 전환이 멈추면 안 된다 · 주소는 로그에 남기지 않는다
        log.warning(json.dumps({"event": "slack_failed", "error": type(e).__name__}))


def _emit(record, level=logging.INFO):
    log.log(level, json.dumps(record, ensure_ascii=False))
    _notify(record)
    return record


def _tg_name(arn):
    # arn:...:targetgroup/<name>/<id> → <name> (로그에 ARN · 계정 ID 를 남기지 않는다)
    return arn.split(":targetgroup/")[-1].split("/")[0]


def get_rule():
    rule = elbv2.describe_rules(RuleArns=[RULE_ARN])["Rules"][0]
    forward = next(a for a in rule["Actions"] if a["Type"] == "forward")
    cfg = forward["ForwardConfig"]
    weights = {tg["TargetGroupArn"]: tg.get("Weight", 0) for tg in cfg["TargetGroups"]}
    return (weights.get(ONPREM_TG_ARN, 0), weights.get(EKS_TG_ARN, 0)), cfg


def set_weights(target, cfg):
    forward = {
        "TargetGroups": [
            {"TargetGroupArn": ONPREM_TG_ARN, "Weight": target[0]},
            {"TargetGroupArn": EKS_TG_ARN, "Weight": target[1]},
        ]
    }
    if "TargetGroupStickinessConfig" in cfg:
        forward["TargetGroupStickinessConfig"] = cfg["TargetGroupStickinessConfig"]
    elbv2.modify_rule(RuleArn=RULE_ARN, Actions=[{"Type": "forward", "ForwardConfig": forward}])


def alarm_state(name):
    alarms = cloudwatch.describe_alarms(AlarmNames=[name], AlarmTypes=["MetricAlarm"])["MetricAlarms"]
    return alarms[0]["StateValue"] if alarms else None


def healthy_count(tg_arn):
    descs = elbv2.describe_target_health(TargetGroupArn=tg_arn)["TargetHealthDescriptions"]
    return sum(1 for d in descs if d["TargetHealth"]["State"] == "healthy")


def status():
    weights, _ = get_rule()
    return {
        "weights": {"onprem": weights[0], "eks": weights[1]},
        "healthy": {
            _tg_name(ONPREM_TG_ARN): healthy_count(ONPREM_TG_ARN),
            _tg_name(EKS_TG_ARN): healthy_count(EKS_TG_ARN),
        },
    }


def switch(target, reason, received, alarm=None, alarm_time=None, require_tg=None):
    record = {
        "event": "switch",
        "reason": reason,
        "alarm": alarm,
        "target": {"onprem": target[0], "eks": target[1]},
        "alarm_state_change_time": _iso(alarm_time),
        "lambda_received_time": _iso(received),
    }

    weights, cfg = get_rule()
    record["before"] = {"onprem": weights[0], "eks": weights[1]}

    if weights == target:
        record["result"] = "already"
        return _emit(record)

    # 옮겨 갈 쪽에 정상 대상이 없으면 바꾸지 않는다 (바꿔도 503 만 나온다)
    if require_tg:
        n = healthy_count(require_tg)
        record["target_healthy"] = n
        if n < 1:
            record["result"] = "skipped_no_healthy_target"
            return _emit(record, logging.ERROR)

    set_weights(target, cfg)
    done = _now()
    record["result"] = "switched"
    record["rule_modified_time"] = _iso(done)
    record["lambda_seconds"] = round((done - received).total_seconds(), 3)
    if alarm_time:
        record["alarm_to_switch_seconds"] = round((done - alarm_time).total_seconds(), 3)
    return _emit(record)


def on_alarm(msg, received):
    name = msg.get("AlarmName")
    state = msg.get("NewStateValue")
    alarm_time = _parse_alarm_time(msg.get("StateChangeTime"))

    if state != "ALARM":
        # 자동 복귀 없음 — 복귀는 {"action": "return"} 으로 사람이 한다
        return _emit({"event": "alarm_ignored", "alarm": name, "state": state,
                      "note": "no auto return", "alarm_state_change_time": _iso(alarm_time)})

    if name not in SWITCH_ALARMS:
        return _emit({"event": "alarm_notify_only", "alarm": name, "state": state,
                      "alarm_state_change_time": _iso(alarm_time)})

    # 재시도로 다시 불렸을 때 그 사이 경보가 풀렸으면(온프레미스 회복) 전환하지 않는다
    current = alarm_state(name)
    if current != "ALARM":
        return _emit({"event": "alarm_cleared", "alarm": name, "state": current,
                      "alarm_state_change_time": _iso(alarm_time)})

    record = switch(FAILOVER, "alarm", received, alarm=name, alarm_time=alarm_time,
                    require_tg=EKS_TG_ARN)

    # EKS 에 정상 대상이 없어 건너뛰면 실패로 끝낸다 → Lambda 비동기 재시도(약 1분 · 2분 뒤 2회).
    # 경보는 ALARM 이 유지되는 동안 다시 알리지 않으므로, 성공으로 끝내면 EKS 가 살아나도 전환되지 않는다.
    if record["result"] == "skipped_no_healthy_target":
        raise RuntimeError(f"switch skipped: no healthy target in {_tg_name(EKS_TG_ARN)} (will retry)")
    return record


def handler(event, context):
    received = _now()

    if "Records" in event:  # SNS
        results = []
        for r in event["Records"]:
            try:
                msg = json.loads(r["Sns"]["Message"])
            except (KeyError, ValueError):
                results.append(_emit({"event": "bad_message"}))
                continue
            results.append(on_alarm(msg, received))
        return results

    action = event.get("action", "status")
    if action == "status":
        return status()
    if action == "failover":
        return switch(FAILOVER, "manual", received, require_tg=EKS_TG_ARN)
    if action == "return":
        return switch(NORMAL, "manual_return", received, require_tg=ONPREM_TG_ARN)
    if action == "notify_test":
        return _emit({"event": "notify_test", "slack_secret_set": bool(SLACK_SECRET)})
    raise ValueError(f"unknown action: {action}")
