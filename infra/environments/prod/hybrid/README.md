# hybrid 루트 — 허브 EC2 · WireGuard 터널 · 라우팅 · 보안 그룹

온프레미스 VM 에서 AWS 퍼블릭 서브넷의 허브 EC2(`team04-prod-wg-hub`)로 **나가는 방향**의 WireGuard 터널을 맺습니다 (ADR-006). 이 터널로 ALB → 온프레미스 Node:30080 요청과 온프레미스 Pod → RDS 요청이 함께 지납니다. 담당은 온프레미스 담당입니다.

ALB · 대상 그룹 2개 · 가중치 규칙은 `alb.tf`, 전환(경보 → SNS → Lambda)은 `alarms.tf` · `switch.tf` · `lambda/switch/index.py` 에 있습니다 (ADR-005 · ADR-011). 사용법과 전환 시간 측정은 아래 8번입니다.

## 만드는 것

| 리소스 | 이름 | 내용 |
|---|---|---|
| EC2 | `team04-prod-wg-hub` | Ubuntu 24.04 · t3.micro · public-a · Source/Dest Check 해제 · IMDSv2 · 루트 볼륨 암호화 |
| Elastic IP | `team04-prod-wg-hub-eip` | VM 의 Endpoint · output 으로 내보내지 않음 |
| Security Group | `team04-prod-wg-hub-sg` | 인바운드 UDP 51820 만 · SSH 없음 (Session Manager) |
| IAM 역할 · 프로파일 | `team04-prod-wg-hub` | `AmazonSSMManagedInstanceCore` 만 · `<permissions_boundary>` |
| 경로 | — | `team04-prod-public-rt` · `team04-prod-private-app-rt`와 생성된 `team04-prod-private-data-rt`에 `192.168.200.0/24 → 허브 ENI` |
| Flow Logs (선택) | `team04-prod-flowlogs-wg-hub` | `enable_flow_logs = true` 일 때 · 허브 ENI |
| ALB | `team04-prod-alb` | 인터넷 · public-a · c · `drop_invalid_header_fields` · DNS 이름은 output 으로 내보내지 않음 |
| Security Group | `team04-prod-alb-sg` | 인바운드 80 (인증서 있으면 443) · 아웃바운드는 터널 대역 30080 · app-sg 8080 만 |
| 대상 그룹 A | `team04-prod-tg-onprem` | 유형 ip · 30080 · 대상 메인 `192.168.200.10 · .11 · .12` + 서브 `.20 · .21 · .22` (AZ all, 허브 경유 · 꺼진 쪽은 unhealthy 로 빠짐) |
| 대상 그룹 B | `team04-prod-tg-eks` | 유형 ip · 8080 · 대상은 ALB Controller 가 TargetGroupBinding 으로 등록 |
| 리스너 · 규칙 | — | 기본 404 · 규칙 `/*` → A 100 : B 0 · `ignore_changes = [action]` (가중치는 전환 Lambda 몫) · Health check `/health` 15초 × 2 |
| 허브 SG 규칙 | — | ALB SG → 30080 (허브가 전달하는 패킷) |
| CloudWatch 경보 | `team04-prod-onprem-down` | 대상 그룹 A `HealthyHostCount` Maximum < 1 · 60초 → **전환** |
| CloudWatch 경보 | `team04-prod-onprem-pending` | `team04/onprem` · `PendingPods` · Minimum · 60초 · 1 이상이면 ALARM · 차원 없이 보내야 함 → **전환** |
| CloudWatch 경보 | `team04-prod-onprem-slow` | 대상 그룹 A `TargetResponseTime` p90 > `slow_threshold_seconds`(2초) · 3분 중 2분 → 알림 전용 (`enable_slow_switch`) |
| CloudWatch 경보 | `team04-prod-onprem-pending-missing` | `PendingPods` 가 3분 동안 안 들어옴 (pending-reporter 멈춤) → 알림 전용 |
| SNS 주제 | `team04-prod-switch` | 위 경보 4개의 ALARM · OK 를 받아 Lambda 로 전달 |
| Lambda | `team04-prod-switch` | Python 3.13 · 리스너 규칙(Priority 100) 가중치 변경 · **자동 복귀 없음** · 옮겨 갈 대상 그룹에 정상 대상이 없으면 바꾸지 않음 |
| Lambda 재시도 설정 | — | 비동기 호출 실패 시 2회 재시도 · 이벤트 최대 10분 (EKS 정상 대상이 없어 건너뛴 경우) |
| IAM 역할 | `team04-prod-lambda-switch` | 그 규칙 하나의 `ModifyRule` · `DescribeRules` · `DescribeTargetHealth` · `DescribeAlarms` · 자기 로그 쓰기만 · `<permissions_boundary>` |
| 로그 그룹 | `/aws/lambda/team04-prod-switch` | 14일 보존 · 전환 시간 측정 기록 |
| Secrets Manager | `team04/prod/slack-webhook` | Slack Webhook 주소 · 상자만 Terraform, 값은 사람이 넣음 · Lambda 역할이 이것 하나만 읽음 |

VPC · 서브넷 · 라우팅 테이블은 network 루트의 것을 이름 · `Team=34` 태그로 조회합니다 (eks 루트와 같은 방식, `terraform_remote_state` 쓰지 않음).

## 대역 · 주소

| 기기 | VM 주소 (enp0s8) | 터널 주소 (wg0) |
|---|---|---|
| 허브 EC2 | public-a 사설 IP | `192.168.200.1` |
| Control Plane | `192.168.56.10` | `192.168.200.10` |
| Worker 1 | `192.168.56.11` | `192.168.200.11` |
| Worker 2 | `192.168.56.12` | `192.168.200.12` |
| 서브 Control Plane (`onprem-sub-cp`) | `192.168.56.20` | `192.168.200.20` |
| 서브 Worker 1 (`onprem-sub-w1`) | `192.168.56.21` | `192.168.200.21` |
| 서브 Worker 2 (`onprem-sub-w2`) | `192.168.56.22` | `192.168.200.22` |

서브 클러스터는 클러스터 담당 PC(메인)를 못 쓰는 날 켜는 예비용입니다. 메인과 같은 구성이고 허브에 Peer 3개가 더 있습니다. **메인과 서브는 한 번에 하나만 켭니다** (둘 다 켜면 트래픽이 나뉘고 RDS 연결도 두 배로 잡음). 대상 그룹 A 에는 6개를 다 넣어 두고, 꺼진 쪽은 unhealthy 로 빠집니다. `onprem-down` 경보는 HealthyHostCount Maximum < 1 이라 켜진 쪽이 정상이면 울리지 않습니다.

서브를 켜는 날 (sub-cp 에서):

```bash
# 대기 중에는 Pod 1개 · 자동 sync 꺼 둠 → 다시 Git 값(HPA 2~10)으로
kubectl -n argocd patch application omwomeok-api-onprem --type merge \
  -p '{"spec":{"syncPolicy":{"automated":{"prune":true,"selfHeal":true}}}}'
# pending-reporter 는 서브에 평소 없음 (메인과 같이 보내면 Minimum 이 0 으로 덮임) → 서브만 켜진 날만 등록
kubectl apply -f ~/manifests/clusters/onprem/prometheus.yml -f ~/manifests/clusters/onprem/pending-reporter.yml
```

끝나면 두 Application 을 지우고 Pod 1개 대기로 되돌립니다 (자동 sync 끄기 → HPA min · max 1 → `scale --replicas=1`).

| 위치 | AllowedIPs |
|---|---|
| 허브 쪽 Peer (Node 마다) | 그 Node 의 터널 주소 `/32` (예: `192.168.200.10/32`) |
| Node 쪽 Peer (허브) | `192.168.200.0/24, 10.214.0.0/16` — `0.0.0.0/0` 금지 |

## 경로 표 (특강 "경로 표" 기준)

| 번호 | 출발 → 도착 | 포트 | 가는 길 | 돌아오는 길 | 상태 |
|---|---|---|---|---|---|
| 0 | 온프레미스 Node ↔ 허브 | ICMP | Node AllowedIPs | 허브 Peer `/32` | 이 PR |
| 0' | 관리용 EC2 → 온프레미스 Node | ICMP | private-app RT `192.168.200.0/24 → 허브` | Node AllowedIPs 의 VPC 대역 | 이 PR (관리용 EC2 SG 의 ICMP 허용은 eks 루트) |
| 1 | ALB → 온프레미스 Node | 30080 | public RT 경로 · 허브 SG (ALB SG → 30080) | 터널 | 경로는 이 PR · SG 규칙은 ALB 와 함께 |
| 2 | 온프레미스 Pod → RDS | 3306 | Node AllowedIPs 의 VPC 대역 · RDS SG (`192.168.200.0/24`) | **DB 서브넷 RT 의 터널 경로** | network 루트 적용 후 hybrid 루트에서 데이터 RT를 자동 조회해 경로 추가 |
| 3 | (없음) 온프레미스 Pod → Redis | - | 캐시를 두지 않기로 해서 만들지 않음 (ADR-007 변경) | - | - |
| 4 | 온프레미스 Pod → S3 | 443 | 인터넷 (NAT 대신 집 회선) · `team04-onprem-app` 키 | 해당 없음 | 터널 안 씀 |

- 온프레미스 Pod 가 VPC 로 나갈 때 Calico `natOutgoing` 으로 출발지가 Node 의 터널 주소(192.168.200.x)가 됩니다. 그래서 RDS 쪽 라우팅 테이블에 터널 경로가 없으면 응답이 돌아오지 못하고 시간 초과가 납니다.
- 허브는 출발지를 바꾸지 않고(MASQUERADE 안 함) 그대로 전달합니다. 상대 쪽에서 누가 보냈는지(어느 Node) 보이고, SG 를 터널 대역으로 좁힐 수 있습니다.

## 1. apply (로컬 VM)

```bash
cd environments/prod/hybrid
cp backend.hcl.example backend.hcl
cp terraform.tfvars.example terraform.tfvars   # 계정 ID · student_id · Boundary ARN 입력 (커밋 금지)
export AWS_PROFILE=team04
terraform init -backend-config=backend.hcl
terraform plan -out=tfplan                     # to add 만 있고 to destroy 0 인지 확인
```

팀 채널(`omwomeok-team`)에 시작을 알리고, PR 의 plan 을 팀원 1명 이상에게 확인받은 뒤 `terraform apply tfplan`. network 루트가 먼저 apply 되어 있어야 합니다 (VPC · public-a · 라우팅 테이블 조회).

## 2. 허브 확인 (Session Manager)

```bash
# 로컬 VM — 인스턴스 ID 만 출력
HUB_ID=$(terraform output -raw hub_instance_id)
aws ssm start-session --target "$HUB_ID"
```

```bash
# 허브 안
sudo systemctl is-active wg-quick@wg0      # active
sudo wg show wg0 listen-port               # 51820
sysctl net.ipv4.ip_forward                 # = 1
sudo cat /etc/wireguard/hub.pub            # 허브 공개 키 (공개 키는 비밀 아님 · 개인 키 hub.key 는 cat 하지 않음)
```

## 3. 온프레미스 Node (CP · Worker 모두)

Node 마다 키를 그 VM 안에서 만들고, 개인 키는 밖으로 내보내지 않습니다. 아래는 CP(`.10`) 예시이고 Worker 는 끝자리만 바꿉니다.

```bash
sudo apt-get update && sudo apt-get install -y wireguard
sudo install -d -m 700 /etc/wireguard

# node.key 가 없을 때만 만든다 — 이미 있으면 그대로 다시 쓴다 (다시 만들면 허브에 공개 키를 다시 등록해야 함)
if sudo test -s /etc/wireguard/node.key; then
  echo "node.key 있음 → 기존 키 사용"
else
  sudo sh -c 'umask 077 && wg genkey > /etc/wireguard/node.key'
  echo "node.key 새로 만듦"
fi
sudo sh -c 'wg pubkey < /etc/wireguard/node.key'   # 이 Node 의 공개 키 → 허브에 등록
```

- 여러 번 실행해도 키는 바뀌지 않습니다. 출력되는 공개 키가 허브에 등록한 값과 같은지만 확인합니다.
- 키를 일부러 바꿀 때만 `node.key` 를 지우고 다시 실행한 뒤, 허브의 그 Node `[Peer]` 의 `PublicKey` 도 새 값으로 바꿉니다.

허브 공개 키와 허브 주소는 화면 공유를 끈 상태에서 입력합니다 (명령 기록에 남지 않게 `read`).

```bash
read -r HUB_PUB            # 허브의 hub.pub 값
read -r -s HUB_IP          # <hub_ip> — 콘솔 EC2 > 탄력적 IP 에서 확인 (화면 공유 끔)

sudo tee /etc/wireguard/wg0.conf >/dev/null <<EOF
[Interface]
Address = 192.168.200.10/24
PostUp = wg set %i private-key /etc/wireguard/node.key

[Peer]
PublicKey = ${HUB_PUB}
Endpoint = ${HUB_IP}:51820
AllowedIPs = 192.168.200.0/24, 10.214.0.0/16
PersistentKeepalive = 25
EOF
sudo chmod 600 /etc/wireguard/wg0.conf
unset HUB_IP
sudo systemctl enable --now wg-quick@wg0
```

- `PersistentKeepalive = 25`: 집 공유기의 NAT 경로를 유지 (없으면 몇 분 뒤 끊김)
- 클러스터 노트북은 절전을 끄고 전원을 연결합니다.

## 4. 허브에 Peer 추가 (Session Manager)

```bash
sudo bash
cat >> /etc/wireguard/wg0.conf <<'EOF'

# cp (192.168.56.10)
[Peer]
PublicKey = <cp 의 공개 키>
AllowedIPs = 192.168.200.10/32

# worker1 (192.168.56.11)
[Peer]
PublicKey = <worker1 의 공개 키>
AllowedIPs = 192.168.200.11/32

# worker2 (192.168.56.12)
[Peer]
PublicKey = <worker2 의 공개 키>
AllowedIPs = 192.168.200.12/32
EOF
wg syncconf wg0 <(wg-quick strip wg0)    # 기존 연결을 끊지 않고 반영 (restart 금지)
wg set wg0 private-key /etc/wireguard/hub.key   # ⚠️ 필수 — syncconf 가 개인 키를 지움 (아래 참고)
wg show wg0                              # 맨 위에 public key 가 보여야 함
exit
```

- 개인 키를 설정 파일에 적지 않고 `PostUp` 으로 읽기 때문에, `wg-quick strip` 결과에는 `PrivateKey` 가 없습니다. `wg syncconf` 는 그 결과를 그대로 적용해 **실행 중인 wg0 의 개인 키를 지웁니다.** 그러면 허브가 Node 의 handshake 를 받고도 응답하지 못합니다 (Node 쪽 `0 B received`). 그래서 syncconf 바로 뒤에 개인 키를 다시 넣습니다.
- 확인: `wg show wg0` 맨 위에 `public key: <hub.pub 값>` 이 없으면 개인 키가 빠진 상태입니다.

## 5. 확인 — 12/04 연결 점검

```bash
# 온프레미스 Node
sudo wg show wg0 latest-handshakes      # 초 단위 최근 시각 (0 이면 한 번도 연결 안 됨)
sudo wg show wg0 transfer               # 받은 양 · 보낸 양 모두 증가
ping -c 3 192.168.200.1                 # 허브 터널 주소
ping -c 3 <hub_private_ip>              # AWS 프라이빗 주소 (10.214.1.x)
```

```bash
# 허브 (AWS → 온프레미스)
ping -c 3 192.168.200.10
ping -c 3 192.168.200.11
ping -c 3 192.168.200.12
```

- `wg show` 전체 출력은 캡처하지 않습니다 (상대 공인 주소가 보임). `latest-handshakes` · `transfer` 만 씁니다.
- 안 올라오면 루트 README 가 아니라 룰북 "터널이 올라오지 않을 때의 확인 순서" 1 ~ 5번 순서대로 확인합니다.

## 6. Calico (EKS 담당 확인)

- Pod 대역 `10.244.0.0/16` (`kubeadm init --pod-network-cidr`, Calico IP 풀도 같은 값)
- IP 자동 선택을 `interface=enp0s8` 로 고정 — 터널을 켠 뒤 wg0 을 잡아 Node 가 NotReady 가 되는 것을 막음
- IP 풀의 `natOutgoing: true` — Pod → VPC 요청의 출발지를 Node 터널 주소로 바꿈 (Pod 대역은 터널로 열지 않음)

## 7. 운영

- 19시: 허브 EC2 는 **중지** (`aws ec2 stop-instances --instance-ids "$HUB_ID"`). 삭제하지 않습니다.
- 09시: 허브 시작 → 온프레미스 VM 켜기 → `latest-handshakes` 확인. 안 붙으면 Node 에서 `sudo systemctl restart wg-quick@wg0`.
- Peer 를 추가할 때는 `wg syncconf` 뒤에 `wg set wg0 private-key /etc/wireguard/hub.key` 를 꼭 같이 씁니다 (restart 하면 모든 Peer 가 잠깐 끊김).
- 키가 노출되면 허브에서 그 Peer 블록을 지우고 그 Node 의 키를 새로 만듭니다.
- 허브를 다시 만들어야 하면 `terraform apply -replace=aws_instance.hub` — 허브 키가 바뀌므로 모든 Node 의 `PublicKey` 를 다시 넣습니다.

## 8. 전환 (경보 → SNS → Lambda)

```
경보 4개 ──ALARM/OK──▶ SNS team04-prod-switch ──▶ Lambda team04-prod-switch ──▶ 리스너 규칙 Priority 100 가중치
```

| 받은 것 | Lambda 동작 |
|---|---|
| `onprem-down` · `onprem-pending` 의 ALARM | `100:0 → 0:100`. 대상 그룹 B 에 정상 대상이 없으면 바꾸지 않고 실패로 끝냄 → Lambda 가 약 1분 · 2분 뒤 2회 재시도 (재시도 때 경보가 풀렸으면 전환 안 함) |
| 재시도까지 다 건너뜀 | 경보는 ALARM 이 유지되는 동안 다시 알리지 않음 → EKS 를 살린 뒤 아래 **수동 `failover`** · 로그에 `skipped_no_healthy_target` |
| `onprem-slow` · `onprem-pending-missing` 의 ALARM | 기록만 (알림 전용) |
| 모든 경보의 OK | 기록만 — **자동 복귀 없음** (12/04 피드백) |
| 이미 `0:100` | 다시 바꾸지 않음 (`already`) |

- 위 모든 경우를 Lambda 가 Slack 에도 한 줄로 보냅니다 (전환 · 복귀 · 전환 못 함 · 알림 전용 경보 · OK). 아래 "Slack 알림" 참고.
- 밤에 허브를 멈추기 전 전환 경보 동작을 끄는 절차는 루트 README "운영 제약"에 있습니다 (접두사 `team04-prod-onprem`, 위 경보 4개 모두 해당).

### 직접 실행 (로컬 VM)

```bash
export AWS_PROFILE=team04 AWS_REGION=ap-northeast-2
FN=$(terraform output -raw switch_function_name)

# 상태: 가중치 · 두 대상 그룹의 정상 대상 수
aws lambda invoke --function-name "$FN" --cli-binary-format raw-in-base64-out \
  --payload '{"action":"status"}' out.json >/dev/null && cat out.json; echo

# 복귀: 100:0 (온프레미스 정상 대상이 1개 이상일 때만 바꿈)
aws lambda invoke --function-name "$FN" --cli-binary-format raw-in-base64-out \
  --payload '{"action":"return"}' out.json >/dev/null && cat out.json; echo

# 손으로 전환 (연습용): 0:100
aws lambda invoke --function-name "$FN" --cli-binary-format raw-in-base64-out \
  --payload '{"action":"failover"}' out.json >/dev/null && cat out.json; echo

# 기록 보기
aws logs tail "/aws/lambda/$FN" --since 30m
```

- 가중치는 콘솔에서 손으로 바꾸지 않습니다. 복귀도 이 함수로 합니다.
- 전환 연습 전에는 `omwomeok-team` 에 알리고, 끝나면 `status` 로 `100:0` 을 확인합니다.

### Slack 알림 (Webhook)

AWS Chatbot 은 계정 권한 경계(서울 · 버지니아만 허용, Chatbot 에 역할 넘기기 불가)로 쓸 수 없어 Incoming Webhook 으로 보냅니다 (12/15 회의).

1. 팀 4 채널에 Incoming Webhook 을 만듭니다 (Slack 앱 설정).
2. 주소를 Secrets Manager `team04/prod/slack-webhook` 에 **본인이 직접** 넣습니다 (ADR-009). 비밀값 상자는 apply 가 만들고 값은 비어 있습니다. 주소는 저장소 · 메신저 · Notion 에 올리지 않습니다.

    ```bash
    read -rs URL   # 붙여 넣기 (화면에 안 보임)
    aws secretsmanager put-secret-value --secret-id team04/prod/slack-webhook --secret-string "$URL"
    unset URL
    ```

3. 시험 메시지를 보냅니다. 가중치는 바뀌지 않습니다.

    ```bash
    aws lambda invoke --function-name "$FN" --cli-binary-format raw-in-base64-out \
      --payload '{"action":"notify_test"}' out.json >/dev/null && cat out.json; echo
    ```

- 값이 비어 있거나 Slack 이 응답하지 않아도 전환은 그대로 합니다. 실패는 로그에 `slack_failed` 로 남습니다 (주소는 남기지 않음).
- Lambda 는 주소를 처음 한 번 읽고 기억합니다. 주소를 바꾼 뒤 바로 반영하려면 apply 로 함수를 다시 배포하거나 몇십 분 기다립니다.

### 전환 시간 측정

**A. 경보 뒤 구간 (경보 → SNS → Lambda → 가중치)** — 온프레미스를 멈추지 않고 경보만 강제로 울립니다.

```bash
aws cloudwatch set-alarm-state --alarm-name team04-prod-onprem-down \
  --state-value ALARM --state-reason "switch pipeline test"
sleep 20
aws logs tail "/aws/lambda/$FN" --since 5m | grep '"event": "switch"'
# 다음 지표 평가 때 경보는 실제 상태(OK)로 돌아가지만 가중치는 그대로 → 위 return 으로 복귀
```

로그 한 줄에 `alarm_state_change_time` · `lambda_received_time` · `rule_modified_time` 과 `alarm_to_switch_seconds`(경보 → 가중치 변경 초)가 남습니다.

**B. 전체 구간 (온프레미스 멈춤 → EKS 응답)** — 두 대상 그룹 모두 정상(`status` 의 healthy ≥ 1)일 때만 합니다.

1. 측정 창을 하나 띄워 1초마다 요청합니다 (ALB 주소는 화면 공유를 끈 상태에서 입력).

    ```bash
    read -r ALB      # <alb_dns>
    while true; do
      printf '%s ' "$(date +%T)"
      curl -s -o /dev/null -m 3 -w '%{http_code} %{time_total}\n' "http://$ALB/health"
      sleep 1
    done | tee switch-$(date +%m%d-%H%M).log
    ```

2. 온프레미스를 멈춥니다 — 터널 끊기 `sudo systemctl stop wg-quick@wg0` 를 Node 3대 모두에서 (앱 `replicas` 0 은 Argo CD 자동 동기화가 되돌릴 수 있음). 멈춘 시각을 적습니다.
3. 로그에서 `alarm_to_switch_seconds` 를 확인하고, 측정 창에서 **첫 실패 시각 → 다시 200 이 나온 시각**을 봅니다.
4. 온프레미스를 되살리고 대상 그룹 A 가 정상이 되면 `return` 으로 복귀합니다. 복귀 시간도 같은 창에서 잽니다.

| 구간 | 예상 (설계 RTO) | 어디서 보나 |
|---|---|---|
| 멈춤 → 대상 비정상 | ~30초 (15초 × 2) | 측정 창 첫 실패 |
| 대상 비정상 → 경보 ALARM | 1~2분 (60초 기간 + 평가 지연) | 로그 `alarm_state_change_time` |
| 경보 → 가중치 변경 | 몇 초 | 로그 `alarm_to_switch_seconds` |
| 합계 (RTO 목표 5분 · 희망 3분) | 2~3분 | 측정 창 실패 → 200 |

잰 값은 그날 설계 문서의 목표 수치 표에 남깁니다 (룰북).

## Notion 에 남길 것 (룰북 "직접 작업하는 것")

- WireGuard 설정 순서(위 2 ~ 4번)와 대역 표 · 주소 표 — **키 값 · 공인 IP 는 남기지 않음**
- 점검 출력: `latest-handshakes` · `transfer` · 양방향 `ping` 결과
- 라우팅과 보안 그룹 규칙 표 (위 "경로 표")
