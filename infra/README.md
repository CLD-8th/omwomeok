# omwomeok-infra

「오늘뭐먹지」 하이브리드 클라우드의 AWS 인프라를 Terraform으로 관리합니다.

## 관리 대상
- 네트워크: VPC, 서브넷, VPN 게이트웨이 EC2 (온프레미스에서 오는 WireGuard 터널의 종단, ADR-006)
- 트래픽: Route 53, ACM, CloudFront, ALB (온프레미스/EKS 두 개의 IP 타깃 그룹, 아래 'ALB와 대상 그룹')
- 점검·오류 대응 (ADR-008)
  - 전환 중 약 2~3분 동안 5xx가 나면 CloudFront가 S3의 점검 페이지를 보여 줍니다.
  - 계획된 점검 때는 ALB 리스너가 고정 응답 503을 보냅니다 (Lambda 없이 처리).
  - 예약 API는 CloudFront에서 캐시하지 않도록 설정합니다.
  - 점검 페이지와 이미지를 같은 S3에 두면 경로를 나눕니다.
- 컴퓨팅: EKS (웜 스탠바이, 낮 동안 앱 Pod 2개), ECR
- 데이터: RDS MySQL (단일 AZ, ADR-001), S3. 캐시는 두지 않습니다 (ADR-007 변경 12/21, 온프레미스 경로 초당 100건 p95 183ms)
- 전환 자동화: CloudWatch 알람 → SNS → Lambda (ALB 리스너 규칙 변경)
- 비밀값: Secrets Manager, EKS Pod Identity (ADR-009)
- IAM: 온프레미스에서 쓰는 IAM 사용자는 직접 만들 수 없고 담당자가 발급합니다 (Rule Book: `team04-ecr-pull` = ECR 읽기, `team04-onprem-app` = 앱이 쓰는 AWS 자원 호출). ⚠️확인: ADR-009는 키를 ECR 읽기 · S3 쓰기 · SNS 발행 · Secrets Manager 읽기 네 가지로 나누는데, Rule Book의 사용자는 둘이라 어떻게 나눌지 팀 확인

## 전환과 복구 목표
| 항목 | 내용 |
|---|---|
| 전환 조건 ① | 온프레미스 대상 그룹의 정상 대상 수가 0인 상태가 1분 지속 → 자동 전환 (온프레미스 다운, 터널 끊김 모두 감지) |
| 전환 조건 ② | 온프레미스 Pending Pod 1분 이상 지속 → 선제 자동 전환 (CloudWatch Pending 지표 → 경보 → SNS → Lambda) |
| 전환 방식 | CloudWatch 경보 → SNS → Lambda가 ALB 리스너 규칙을 EKS 대상 그룹으로 변경 |
| 복귀 | 온프레미스 정상 확인 후 리스너 규칙을 수동으로 복귀 |
| RTO | 5분 이내 (목표 3분) |
| RPO | DB 0, 이미지 0 (두 환경이 S3 하나를 사용, ADR-004 B안 · 11/30 MinIO 폐기) |

## ALB와 대상 그룹 (ADR-011)
ALB는 Ingress가 아니라 Terraform(hybrid 루트)으로 만듭니다. Ingress로 만들면 ALB가 EKS 클러스터에 속해 온프레미스 대상을 묶을 수 없고, 클러스터를 지우면 ALB도 지워지기 때문입니다.

| 항목 | 내용 |
|---|---|
| 구성 | ALB 하나 + 대상 그룹 A(온프레미스) + 대상 그룹 B(EKS) + 가중치 리스너 규칙 하나 |
| 대상 그룹 A | 유형 `ip`, 대상은 Node 터널 주소:30080 (AZ all), 코드로 등록 |
| 대상 그룹 B | EKS Pod 주소를 TargetGroupBinding이 따라 등록 (manifest의 `overlays/eks`) |
| 가중치 | 평소 `100:0`, 전환 시 `0:100` (온프레미스 : EKS), 값은 Lambda가 바꿈 |
| `ignore_changes` | 리스너 규칙에 `ignore_changes = [action]` (없으면 다음 `terraform apply`가 Lambda가 바꾼 가중치를 `100:0`으로 되돌림) |
| Health check | 경로 `/health`, 15초 간격, 2번 연속 결과로 상태 변경 (약 30초). 가중치가 0인 EKS 쪽도 계속 확인 |
| 리스너 | HTTPS 443 + ACM 인증서, 규칙에 맞지 않는 요청은 고정 응답 404 |
| 허브 EC2 Security Group | "ALB Security Group → 30080" 허용 (출발지를 대역이 아니라 Security Group으로 지정) |
| Route 53 | ALB를 alias로 가리킬 때 `evaluate_target_health = false` (대상 그룹 하나만 비정상이어도 ALB 전체를 비정상으로 보지 않게) |

- 매니페스트의 TargetGroupBinding은 이름 `team04-prod-tg-eks`와 ALB 보안 그룹을 사용합니다. 12/04에 Pod 재배포 후 대상 그룹에 새 Pod IP가 등록되는지 확인합니다. 이름 기반 등록이 실패하면 ADR-011의 ARN 방식으로 전환합니다. 저장소 세 개(app · infra · manifests)는 11/26부터 비공개이고, Argo CD는 읽기 전용 deploy key로 manifests를 읽습니다.

## 터널 (ADR-006)
- 온프레미스 VM이 AWS 퍼블릭 서브넷의 VPN 게이트웨이 EC2로 나가는 방향의 WireGuard 터널입니다. 이 터널로 ALB → 온프레미스 앱 요청과 온프레미스 앱 → RDS 요청이 함께 지납니다.
- 허브 EC2: 퍼블릭 서브넷, Elastic IP, Source/Destination Check 해제, `ip_forward = 1`. Security Group은 인터넷에 UDP 51820 하나만 열고, SSH 대신 Session Manager로 접속합니다.
- 별도 Terraform 루트(`hybrid`, state 키 `prod/hybrid/terraform.tfstate`)로 만들고 Role에는 Permissions Boundary를 붙입니다 (IMDSv2, 루트 볼륨 암호화).
- AllowedIPs: 허브 쪽은 Node마다 터널 주소 하나(/32), Node 쪽은 터널 대역 + VPC 대역만 (`0.0.0.0/0` 금지). Pod가 도는 모든 Node(Control Plane · Worker)가 Peer여야 합니다.
- ALB가 있는 모든 퍼블릭 서브넷의 라우팅 테이블에 터널 대역 경로를 넣습니다 (하나라도 빠지면 그 서브넷에서 나간 Health check만 실패).
- 허브 EC2는 매일 삭제하지 않고 **중지**합니다 (삭제하면 허브 키가 바뀌어 모든 Peer를 다시 맞춰야 함). 중지 중에도 Elastic IP 요금이 나옵니다.
- 허브 EC2가 단일 장애 지점이지만 끊기면 EKS로 전환되는 구조라 이중화하지 않습니다.
- Elastic IP는 output으로 내보내지 않고, WireGuard 키와 설정 파일은 레포와 발표 자료에 넣지 않습니다. 키가 노출되면 허브에서 그 Peer 블록을 지우고 키를 새로 만듭니다.

### 네트워크 대역
| 대역 | 값 |
|---|---|
| VPC | `10.214.0.0/16` (**4팀 고정값**, Rule Book: 1팀 `10.211` · 2팀 `10.212` · 3팀 `10.213` · 4팀 `10.214` · 5팀 `10.215`, 모두 `/16`) |
| 터널 | `192.168.200.0/24` (11/26 확정. 허브 EC2 `.1`, Node는 VM 주소 끝자리와 같게 지정) |
| VM (Node) | `192.168.56.0/24` (VirtualBox 호스트 전용) |
| 온프레미스 Pod | `10.244.0.0/16` |
| 온프레미스 Service | `10.96.0.0/12` |
| EKS Service | `172.20.0.0/16` (Terraform에서 직접 지정, 기본값 `10.100.0.0/16`은 온프레미스 Service 대역 안이라 겹침) |

여섯 대역이 서로 겹치지 않아야 하고, VPC 서브넷은 VM의 NAT 대역(`10.0.2.0/24`)과도 겹치면 안 됩니다. 집 공유기 대역(예: `192.168.0.0/24` · `192.168.1.0/24`)과도 겹치지 않는지 확인합니다. 대역을 바꾸면 이 표(설계 문서의 대역 표)에도 기재합니다.

## 기술 과제 (ADR-003, 11/26 확정)
- 09 DR (온프레미스 담당): ADR-002의 RTO(5분 이내)를 12/18 전환 점검에서 실제로 측정
- 01 Node 자동 확장 (EKS 담당): 전환 직후 EKS가 피크(초당 100건)를 받을 때 노드가 늘어나도록 구성
- 06 App of Apps (앱 담당): 클러스터마다 Root Application을 두고 Git으로 배포 대상을 관리

## 구성

- [VPC · 서브넷 · NAT](environments/prod/network/README.md)
- [EKS · ECR · CI 역할](environments/prod/eks/README.md)
- [허브 EC2 · WireGuard 터널 · 라우팅 · 보안 그룹](environments/prod/hybrid/README.md)
- [사진 버킷 (data 루트)](environments/prod/data/README.md)
- EKS의 AWS 리소스 생성 전 검증은 아래 명령으로 실행합니다.

```bash
terraform fmt -check -recursive environments/prod/eks
terraform -chdir=environments/prod/eks init -backend=false -input=false
terraform -chdir=environments/prod/eks validate
```

## 운영 제약
- AWS 리소스는 11/30부터 09~19시에만 사용합니다.
- 매일 19시 전에 Node, NAT, RDS, VPN EC2를 정지합니다. `apply` · `destroy`는 시간이 걸리므로 **18:30에는 시작**합니다.
  - 종료 순서: **전환 경보 동작 끄기** → Cluster Autoscaler 끄기 → Node 0대 → NAT 끄기 → RDS 중지 → 허브 EC2 · 관리용 EC2 중지 → 온프레미스 VM 종료
  - 시작 순서: RDS 시작 → NAT 켜기 → **관리용 EC2 시작** → Node 올리기 → Cluster Autoscaler 켜기 → 허브 EC2 시작 → 온프레미스 VM 켜기 → 터널 확인 → **가중치 확인 (`100:0` 이 아니면 복귀) → 전환 경보 동작 켜기**
  - 관리용 EC2 는 **NAT 를 켠 뒤에** 시작합니다. 사설 서브넷이라 NAT 없이 켜지면 SSM Agent 가 SSM 에 연결하지 못하고 (`i/o timeout`), NAT 가 생긴 뒤에도 곧바로 다시 붙지 않아 재부팅해야 했습니다 (12/09). 허브 EC2 는 공개 서브넷이라 순서와 무관합니다.
  - 시작 뒤 확인: 두 클러스터의 Node `Ready` · 터널 응답 · Target Group 둘의 상태 · 가중치가 평소 비율(`100:0`)
  - EKS Node 단계 (ADR-012): 낮에는 Cluster Autoscaler가 노드 수(desired)를 정하므로, Autoscaler를 먼저 끄지 않으면 0대로 줄인 노드를 다시 늘릴 수 있습니다. Terraform은 min · desired를 처음에만 정하고(`ignore_changes`) 이 값을 되돌리지 않으며, Argo CD도 Autoscaler의 `replicas`를 비교하지 않습니다. 그래서 아래 명령으로 바꿔도 다음 `apply` · sync와 충돌하지 않습니다.

    ```bash
    # bash 에서 실행 (zsh 는 $NG 같은 변수를 띄어쓰기로 나누지 않아 명령이 실패함)
    # kubectl 줄은 관리용 EC2에서 실행 (EKS API는 VPC 안에서만 열림) · aws eks 줄은 어디서나 가능
    export AWS_PROFILE=team04 AWS_REGION=ap-northeast-2
    NG="--cluster-name team04-prod-eks --nodegroup-name team04-prod-workers"
    # Deployment 이름은 Helm이 정하므로 라벨로 찾음 (EKS를 만든 뒤 `kubectl -n kube-system get deploy -l app.kubernetes.io/name=aws-cluster-autoscaler`로 한 번 확인)
    CA="-n kube-system deploy -l app.kubernetes.io/name=aws-cluster-autoscaler"

    # 18:30 종료: Autoscaler 0 → Node 0
    kubectl scale $CA --replicas=0
    aws eks update-nodegroup-config $NG --scaling-config minSize=0,maxSize=4,desiredSize=0
    aws eks wait nodegroup-active $NG   # 끝나면 다음 단계(NAT)로

    # 09:00 시작: Node 3 → Ready 확인 → Autoscaler 1
    aws eks update-nodegroup-config $NG --scaling-config minSize=3,maxSize=4,desiredSize=3
    aws eks wait nodegroup-active $NG
    kubectl wait --for=condition=Ready node --all --timeout=10m
    kubectl scale $CA --replicas=1
    ```
  - 종료해 둔 동안에는 멈춤 경보가 울리는 것이 정상입니다. Slack 채널에 "종료 작업"이라고 남겨 장애와 구분합니다.
- 정지 대상은 Node, NAT, RDS, VPN EC2입니다. ElastiCache 는 만들지 않아서 따로 챙길 것이 없습니다 (ADR-007 변경, 12/21).
- 밤사이 전환 막기 (12/04 피드백): 19시에 허브 EC2 를 멈추면 온프레미스 대상이 비정상이 되어 멈춤 경보 → Lambda 가 `0:100` 으로 전환하고, 자동 복귀가 없어 다음 날 아침까지 그대로 남습니다. 그래서 종료할 때 **허브를 멈추기 전에 전환 경보의 동작을 끄고**, 아침에 터널 · 대상 그룹이 정상이고 가중치가 `100:0` 인 것을 확인한 **뒤에 다시 켭니다**. 동작만 끄는 것이라 경보 상태는 계속 바뀌고, 낮의 전환에는 영향이 없습니다.

    ```bash
    # bash 에서 실행 · 전환 경보 = 이름이 team04-prod-onprem 으로 시작하는 경보 (멈춤 · Pending)
    export AWS_PROFILE=team04 AWS_REGION=ap-northeast-2
    ALARMS=$(aws cloudwatch describe-alarms --alarm-name-prefix team04-prod-onprem --query 'MetricAlarms[].AlarmName' --output text)

    # 18:30 종료 맨 처음
    aws cloudwatch disable-alarm-actions --alarm-names $ALARMS

    # 09:00 시작 맨 끝 : 가중치 출력 → team04-prod-tg-onprem 100 · team04-prod-tg-eks 0 이어야 함
    LB=$(aws elbv2 describe-load-balancers --names team04-prod-alb --query 'LoadBalancers[0].LoadBalancerArn' --output text)
    for L in $(aws elbv2 describe-listeners --load-balancer-arn "$LB" --query 'Listeners[].ListenerArn' --output text); do
      aws elbv2 describe-rules --listener-arn "$L" --query 'Rules[?Priority==`"100"`].Actions[0].ForwardConfig.TargetGroups[].[TargetGroupArn,Weight]' --output text
    done | sed -E 's#.*targetgroup/([^/]+)/[^[:space:]]*#\1#'
    # 0:100 이면 온프레미스 정상을 확인한 뒤 전환 Lambda 를 복귀 요청으로 실행 (ADR-005 · 콘솔에서 손으로 바꾸지 않음)
    aws cloudwatch enable-alarm-actions --alarm-names $ALARMS
    ```
  - 가중치가 `0:100` 일 때 Slack 알림은 전환 Lambda 가 전환하면서 보냅니다 (ADR-005 · 경보 · SNS · Lambda 작업에 포함).
- CloudFront용 ACM 인증서는 us-east-1 리전에서 발급해야 합니다 (ADR-008). 나머지 리소스와 리전이 달라 provider를 따로 지정합니다. ALB용 인증서는 서울 리전에서 별도로 발급합니다.

## 지켜야 할 것 (Rule Book)
### 변경과 작업
- 변경은 **PR**로 올리고 팀원 1명 이상이 확인한 뒤 반영합니다. 이 저장소는 PR의 `plan` 결과를 확인한 뒤 `apply`합니다.
- `apply` · `destroy`는 한 번에 한 사람이 하고, 시작 전에 팀 채널(`omwomeok-team`)에 알립니다. 잠금 오류가 나도 `force-unlock` 전에 팀에 먼저 확인합니다.
- `plan`의 `to destroy` 숫자를 매번 확인하고, 예상하지 않은 삭제가 있으면 `apply`하지 않습니다.
- 콘솔 · CLI로 직접 만든 것(`ManagedBy=manual`, Route 53 · ACM · CloudFront 등)은 Notion의 "직접 만든 리소스" 목록에 이름 · 만든 이유 · 지우는 방법을 남깁니다 (`terraform destroy`로 지워지지 않음).
- ALB 가중치는 Lambda가 바꾸는 값이라 `ignore_changes`를 유지하고 콘솔에서 손으로 바꾸지 않습니다. 전환 연습으로 바꿀 때는 팀 채널에 먼저 알리고 끝난 뒤 평소 비율로 되돌립니다.
- 다른 팀 리소스와 공용 리소스(`Protected` 태그, 이름이 `shared-`로 시작하는 것, GitHub OIDC 공급자)는 새로 만들거나 고치지 않습니다. 수정 · 삭제 전에 이름(`team04-`)과 `Team` 태그가 우리 팀 것인지 확인합니다.
- Terraform state 키는 `prod/(루트)/terraform.tfstate`이고, CI Role의 state 권한 경로와 워크플로 경로 필터도 `prod`로 맞춥니다. state 버킷은 `<tfstate_bucket>` 하나를 모든 루트가 함께 쓰고 (12/01 생성), 지우지 않습니다.

### 태그 5개 (모든 리소스)
| 태그 | 값 | 뜻 |
|---|---|---|
| `Team` | `34` (4팀, 팀 번호는 31~35) | 어느 팀의 리소스인가 |
| `Project` | `omwomeok` | 저장소 · 도메인과 같은 값 |
| `Environment` | `prod` | `onprem` · `dev` 같은 값은 쓰지 않음 (단계와 위치는 다른 축) |
| `Owner` | 그 루트의 담당 팀원의 `<student_id>` | `apply`를 실행한 사람이 아니라 담당 팀원으로 고정 |
| `ManagedBy` | `terraform` · `kubernetes`(ALB Controller · EBS CSI) · `manual`(콘솔 · CLI) | 무엇으로 고쳐야 하는가 |

- 다섯 태그는 provider의 `default_tags` 한 곳에서만 관리하고, 개별 리소스의 `tags`에는 `Name`과 추가 태그(`Component` = 루트 이름, `Target` = `onprem` · `eks`, `Temporary` = 연습용)만 적습니다.
- 태그 키는 대소문자를 구분합니다 (`team`과 `Team`은 다른 태그). 태그 값에 비밀 · 개인정보를 넣지 않습니다.

### 이름
- AWS 리소스 이름은 `team04-<env>-<resource>` 형식입니다 (예: `team04-prod-vpc`). **프로젝트 이름은 이름에 넣지 않고** `Project` 태그로 붙입니다. 영문 소문자 · 숫자 · 하이픈만 쓰고, ALB · Target Group 이름은 32자 제한입니다.

| 리소스 | 이름 |
|---|---|
| 허브 EC2 (VPN 게이트웨이) | `team04-prod-wg-hub` |
| ALB | `team04-prod-alb` |
| Target Group (온프레미스 · EKS) | `team04-prod-tg-onprem` · `team04-prod-tg-eks` |
| CloudWatch Alarm (멈춤) | `team04-prod-onprem-down` (우리 전환 조건은 ADR-005의 ① 정상 대상 0 · ② Pending Pod라 "느림" 경보는 없음) |
| SNS Topic · Lambda (전환) | `team04-prod-switch` |

- 형식이 다른 것: S3 버킷 `team04-<용도>-<만든 날짜>`(전 세계에서 유일해야 해서 날짜를 붙임), ECR 저장소 `team04/omwomeok`, Secrets Manager `team04/prod/<name>`, Kubernetes 리소스는 접두사 없음(Namespace `omwomeok`, 두 클러스터가 같은 이름).
- **IAM 역할 · 정책**은 `team04-prod-<대상>-<용도>`이고, 이름이 `team04-`로 시작하지 않으면 만들 수 없습니다. 역할에는 권한 경계 `<permissions_boundary>`를 함께 지정합니다. 역할 하나에 일 하나만 맡기고, 리소스 수준 제한을 지원하는 정책 작업은 팀 리소스로 좁힙니다. 범위를 지정할 수 없는 조회 및 ECR 로그인에는 `Resource = "*"`를 사용합니다.

| 역할을 쓰는 주체 | 이름 |
|---|---|
| EKS 클러스터 · Node | `team04-prod-eks-cluster` · `team04-prod-eks-node` |
| 관리용 EC2 · 허브 EC2 | `team04-prod-admin-ec2` · `team04-prod-wg-hub` |
| Pod (Pod Identity) | `team04-prod-pod-<service_account>` (예: `team04-prod-pod-external-secrets`) |
| Lambda (전환) | `team04-prod-lambda-switch` |
| GitHub Actions 이미지 push | `team04-prod-gha-ecr-push` (app 저장소 Actions 변수 `AWS_ROLE_ARN`의 값) |
| GitHub Actions plan | `team04-prod-gha-tf-plan` |

- GitHub Actions 역할의 신뢰 조건은 **저장소와 브랜치로 고정**합니다: `repo:<github_org>@320804158/project3-team04-omwomeok-app@1468242900:ref:refs/heads/main`. 그래서 main이 아닌 브랜치에서는 AWS 로그인이 되지 않습니다.

### 비밀과 키
- 비밀 정보, 키, `.tfstate`, `.tfvars`, `tfplan`, `apply` 출력을 저장한 파일은 Git에 올리지 않습니다 (`push` 전에 `git status`로 확인). WireGuard 키와 설정 파일도 레포에 넣지 않습니다.
- 터널 허용 CIDR(AllowedIPs)은 이 문서의 대역 표에 있는 값만 엽니다. 허브의 Security Group은 UDP 51820만 열고 SSH(22)는 열지 않습니다 (Session Manager 사용).
- 공인 IP · Elastic IP · ALB 주소는 문서에 그대로 적지 않고 `<hub_ip>` · `<alb_dns>`처럼 자리표시로 씁니다. `wg show` 전체 출력을 캡처하지 않고 `sudo wg show wg0 latest-handshakes`를 씁니다.
- `terraform output`을 옵션 없이 실행하거나 `apply` 출력을 화면 공유 중에 스크롤하지 않습니다 (엔드포인트 · ARN이 노출됨).
- GitHub Actions에는 AWS 키를 넣지 않고 OIDC 역할을 씁니다.

## 관련 문서
팀 Notion의 요구사항 정의서와 ADR 문서

## 담당
<작성 예정>
