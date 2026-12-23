# omwomeok-manifest

「오늘뭐먹지」의 쿠버네티스 매니페스트(kustomize)입니다. 온프레미스와 EKS 두 클러스터에서 같은 base를 쓰고, 환경별 차이는 overlay로 나눕니다.

- 온프레미스: VirtualBox VM 위의 kubeadm 클러스터 (평상시 처리)
- EKS: 장애 시 이어받는 클러스터 (웜 스탠바이)

## 구성
```
manifest/
├─ apps/
│  ├─ omwomeok-api/
│  │  ├─ base/            # 공통 Deployment, Service, ExternalSecret
│  │  └─ overlays/
│  │     ├─ onprem/       # 평상시 (온프레미스)
│  │     └─ eks/          # 장애 대응 (웜 스탠바이)
│  └─ monitoring/         # Prometheus, Alertmanager (예정)
├─ bootstrap/             # 각 클러스터의 Argo CD 루트 앱
├─ clusters/
│  ├─ onprem/             # 온프레미스 클러스터에 적용할 구성
│  └─ eks/                # EKS 클러스터에 적용할 구성
└─ README.md
```

## 환경 차이
| 항목 | onprem | eks |
|---|---|---|
| 역할 | 평상시 트래픽 처리 | 장애 시 대체, 평소 대기(앱 Pod 2개) |
| 이미지 저장소 | S3 (team04-onprem-app 키, Secret `onprem-app-s3`) | S3 (Pod Identity) |
| 이미지 받기 | ECR (읽기 전용 키) | ECR |
| 비밀값 | ESO + `team04-onprem-app` 키 (Secret `aws-secrets-reader` · Secrets Manager `team04/prod/*` 는 **읽기만** · 같은 사용자 키에 사진 버킷 읽기 · 쓰기 권한도 있어 키 전체는 읽기 전용이 아님 · 키 Secret 을 만드는 방식은 12/04 전 확정) | ESO + Pod Identity |
| `SERVED_ENV` | `onprem` | `eks` |
| 라벨 | `site: onprem`, `environment: prod` | `site: eks`, `environment: prod` |
| Service | NodePort `30080` (번호 고정, 대상 그룹 등록이 어긋나지 않게) | ClusterIP (TargetGroupBinding으로 ALB 연결) |
| 이미지 태그 | `base/kustomization.yaml` 한 곳 (두 overlay가 물려받음, CI가 이 파일만 갱신) | 같은 값 |

## 두 클러스터를 하나의 서비스로 보이게 하는 조건
- 같은 이미지: ECR 하나
- 같은 매니페스트: base를 공유하고 `overlays/onprem` · `overlays/eks`만 분리
- 같은 데이터: RDS 하나를 두 환경이 함께 사용 (캐시는 두지 않음, ADR-007)
- Pod에 상태 없음: 로그인은 JWT 토큰, 이미지는 S3 하나 (ADR-004 B안 · MinIO 커뮤니티 버전 관리 중단으로 11/30 변경)

## EKS 입구 연결 (ADR-011)
- ALB · 대상 그룹 · 리스너 규칙은 Terraform(infra 레포)이 만들고, 이 저장소는 EKS Pod를 대상 그룹 B에 등록하는 `TargetGroupBinding`만 가집니다 (`overlays/eks`, Argo CD로 배포).
- `TargetGroupBinding`에 `networking.ingress`로 "ALB Security Group → Pod 8080"을 허용합니다. 없으면 EKS 대상 그룹 Health check가 실패합니다.
- 대상 그룹은 이름 `team04-prod-tg-eks`로 가리킵니다 (`targetGroupName`, ALB Controller v2.11 이상). Terraform의 대상 그룹 이름(유형 `ip`)과 정확히 같아야 하고, 이름이 같으면 대상 그룹을 다시 만들어도 여기를 고치지 않습니다.
- 12/04에 EKS Pod를 다시 배포해 대상 그룹 B의 대상이 새 Pod 주소로 바뀌는지 확인합니다 (#4438). 평소에도 작업 시작 때 대상 그룹 B가 healthy인지 봅니다 (가중치 0이어도 Health check는 계속됨).
- 자리표시 `<alb_sg_id>`는 infra 담당에게 받습니다.
- PROJECT 2의 Ingress는 `overlays/eks`에서 뺍니다 (ALB가 둘이 되지 않게).
- Service는 `externalTrafficPolicy` 기본값(Cluster)을 유지합니다. 앱이 보는 출발지는 Node 주소이므로 사용자 주소는 `X-Forwarded-For` 헤더로 확인합니다.

## 모니터링과 선제 전환
- 온프레미스 Prometheus가 Pending Pod를 감지하고, 1분 이상 지속되면 Alertmanager가 SNS로 알립니다.
- 이후 SNS → Lambda가 ALB 리스너 규칙을 EKS로 바꿉니다 (전환 조건 ②, ADR-005).
- Alertmanager의 SNS 발행용 키는 발행 전용 최소 권한 키를 Secret으로 보관하고 레포에는 올리지 않습니다. ⚠️확인: 아키텍처 사진은 Alertmanager가 EKS의 monitoring 네임스페이스에 있음 (ADR-005는 온프레미스 Alertmanager라 이 문서가 맞음, 사진을 고칠지 팀 확인)
- 경보는 Slack으로도 알립니다 (Rule Book의 채널: `omwomeok-alerts` 경보 · `omwomeok-deploy` 배포 · 전환 알림 · `omwomeok-team` 작업 알림). Webhook URL은 채널마다 따로 만들어 Secrets Manager에만 두고 저장소에는 넣지 않습니다.

## 배포
각 클러스터에 설치한 Argo CD가 Git의 overlay를 동기화합니다. `kubectl`로 직접 만들지 않습니다.

| 클러스터 | Argo CD가 동기화하는 경로 |
|---|---|
| onprem | `apps/omwomeok-api/overlays/onprem` 등 |
| eks | `apps/omwomeok-api/overlays/eks` 등 |

- Argo CD는 클러스터마다 하나씩 설치하고, 이 저장소를 클러스터마다 따로 등록한 **읽기 전용 deploy key**로 읽습니다 (SSH 주소, `chore/argocd-ssh-repourl` 브랜치). 키는 Git에 넣지 않습니다.
- 이 저장소는 **비공개**입니다 (11/26 app · infra · manifests 모두 비공개로 변경, ADR-011 수정). 대상 그룹은 ARN 대신 이름(`team04-prod-tg-eks`)으로 가리킵니다.
  12/04 확인에서 Pod를 다시 배포해도 대상 그룹의 대상이 새 Pod 주소로 바뀌지 않으면(aws-load-balancer-controller #4438) `targetGroupARN` 방식으로만 바꾸면 됩니다 (저장소가 이미 비공개라 ARN이 들어가도 되고, deploy key 설정은 그대로 둠).
- 네임스페이스: `omwomeok`
- 이미지: `<계정ID>.dkr.ecr.<리전>.amazonaws.com/team04/omwomeok:<태그>`

### Argo CD Git 확인 주기 (ADR-013, 직접 작업)
- 기본값은 2분 + 무작위 최대 1분이라 manifests 커밋 뒤 최대 3분 동안 알아채지 못합니다 (12/10 측정: manifests 커밋 → 온프레미스 4분 10초 · EKS 5분 15초).
- 두 클러스터 모두 확인 주기를 1분, 무작위 대기를 0으로 둡니다. Argo CD는 직접 설치한 것이라 `argocd-cm`을 이 저장소로 관리하지 않습니다 (Git으로 관리하면 설치 때 들어간 다른 설정을 덮어씀).
- Argo CD를 다시 설치하면 아래를 다시 실행합니다. 설정을 읽는 repo-server · application-controller만 재시작합니다.

```bash
kubectl -n argocd patch cm argocd-cm --type merge \
  -p '{"data":{"timeout.reconciliation":"60s","timeout.reconciliation.jitter":"0s"}}'
kubectl -n argocd rollout restart deploy/argocd-repo-server sts/argocd-application-controller
kubectl -n argocd get cm argocd-cm -o jsonpath='{.data.timeout\.reconciliation}'   # 60s 확인
```

## 지켜야 할 것
- 클러스터 안 리소스는 Git(Argo CD)으로만 만들고 `kubectl`로 직접 만들지 않습니다.
- 앱이 쓰는 비밀(`DB_USER`, `DB_PASSWORD`, `JWT_SECRET`)은 ESO가 Secrets Manager에서 읽어 만듭니다. Secret 실제 값은 커밋하지 않습니다. ESO가 Secrets Manager에서 읽도록 참조만 두고, 필요하면 값을 비운 `*-secret.example.yaml`만 올립니다.
- 이미지 태그는 `latest` 대신 버전이나 커밋 해시를 씁니다.
- 변경은 PR로 올리고 팀원 1명 이상이 확인한 뒤 반영합니다.
- 코드로 만들 수 없는 직접 작업(온프레미스의 `ecr-pull` · `aws-secrets-reader` Secret 생성, Argo CD 최초 설치와 root Application 등록)은 명령의 형태와 갱신 방법만 Notion에 남깁니다 (값은 남기지 않음). 키를 Secret으로 넣을 때는 화면 공유를 끄고 `read -r -s`로 입력합니다.
- 이 저장소에서 `git diff`를 옵션 없이 실행하지 않고 `git diff --stat`을 씁니다 (ARN · 엔드포인트가 화면에 보임). `kubectl get secret -o yaml`도 값이 그대로 출력되므로 화면 공유 중에 쓰지 않습니다.
- 온프레미스가 꺼져 있으면 EKS로 넘어가 있는 것이 정상입니다. 작업을 시작할 때 Target Group의 상태와 가중치가 평소 비율(`100:0`)인지 먼저 확인합니다.
- 이미지 주소와 태그는 `base/kustomization.yaml` 한 곳에만 둡니다. overlay에 `images`를 두면 한쪽만 바뀌어 두 클러스터의 버전이 어긋납니다.

## 담당
<작성 예정>
