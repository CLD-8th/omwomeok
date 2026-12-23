# data 루트 — 사진 버킷 · 공용 JWT 키 · RDS

담당: 온프레미스 담당 (`<owner_id>`). state 키 `prod/data/terraform.tfstate`.

## 사진 버킷 (ADR-004 B안, 11/30)

온프레미스 · EKS 두 환경이 S3 버킷 하나를 함께 씁니다. 앱이 S3 에서 읽어 응답으로 내려주므로(`GetObject`) 버킷은 완전히 비공개입니다. 전환 중에도 EKS 가 올리므로(업로드 허용) 역방향 복제가 필요 없고, 사진 RPO 는 0 입니다.

| 항목 | 설정 | 이유 |
|---|---|---|
| 이름 | `team04-images-<만든 날짜>` | 룰북 S3 형식 (전 세계에서 유일) |
| 공개 접근 | 4개 모두 차단 · ACL 사용 안 함 (`BucketOwnerEnforced`) | 앱만 읽고 씀 |
| 암호화 | SSE-S3 (AES256) · Bucket Key | 기본 암호화 |
| 전송 | HTTPS 가 아닌 요청 거부 (버킷 정책) | |
| 버전 | 켬 · 이전 버전 7일 보관 | 실수로 지운 사진 복구 (데이터 손상 RPO) · 버킷이 계속 커지지 않게 |
| 삭제 보호 | `force_destroy = false` | 사진이 남아 있으면 destroy 실패 |

### 누가 접근하는가

| 환경 | 자격 | 권한 | 설정하는 곳 |
|---|---|---|---|
| EKS | Pod Identity `team04-prod-pod-omwomeok-api` | 이 버킷 객체 읽기 · 쓰기 · 삭제 | eks 루트 `image_bucket_name` |
| 온프레미스 | `team04-onprem-app` 키 (담당자 발급) | 이 버킷 객체 읽기 · 쓰기 · 삭제 (+ Secrets Manager `team04/prod/*` 읽기 · CloudWatch 지표) | 담당자에게 버킷 ARN 전달 |

## 공용 JWT 서명 키 (ADR-009)

`team04/prod/jwt-signing-key`는 EKS와 온프레미스 ExternalSecret이 읽는 공용 HS256 키입니다. AWS Secrets Manager가 64자의 키를 생성하고 Terraform 1.11 이상의 쓰기 전용 인수로 저장합니다. 키 값은 Terraform plan 및 state에 남지 않습니다. 키 교체 시 기존 로그인 토큰은 무효가 됩니다.

## 공용 RDS MySQL (ADR-001)

- 두 프라이빗 데이터 서브넷을 사용하는 단일 AZ RDS입니다. 3306은 EKS 앱 노드, 초기화에 사용하는 관리용 EC2, 온프레미스 터널 대역에서 허용합니다.
- RDS 관리자는 AWS가 관리하는 별도 비밀번호를 사용합니다. 두 클러스터의 ESO는 `team04/prod/db`에서 앱 전용 계정 `omwomeok`의 정보를 읽고 `team04/prod/omwomeok-api`에서 JDBC 주소를 읽습니다. JDBC 연결은 TLS를 사용합니다.
- 첫 적용 후 관리용 EC2를 경유해 MySQL에 접속합니다. RDS 관리자 권한으로 `team04/prod/db`에 저장된 비밀번호를 사용해 앱 사용자를 생성하고, 앱의 스키마 마이그레이션과 예약 기능에 필요한 권한을 `omwomeok.*`에만 부여합니다. 앱 사용자로 DB 접속을 확인한 뒤 EKS ESO의 `enable_app_data_access`를 적용합니다.
- 온프레미스에는 교육 담당자가 발급한 ECR 읽기 사용자와 앱 사용자의 Kubernetes Secret이 필요합니다. 팀원의 온프레미스 클러스터에서 Argo CD, 앱 Pod, NodePort `/health`를 확인합니다.
- 이 RDS도 팀의 19시 종료 절차에 포함합니다.

## apply (로컬 VM)

```bash
cd environments/prod/data
cp backend.hcl.example backend.hcl
cp terraform.tfvars.example terraform.tfvars   # 계정 ID 입력 · 버킷 날짜를 apply 하는 날로 (커밋 금지)
export AWS_PROFILE=team04
terraform init -backend-config=backend.hcl
terraform plan -out=tfplan
```

팀 채널(`omwomeok-team`)에 알리고, PR 의 plan 을 팀원 1명 이상에게 확인받은 뒤 `terraform apply tfplan`.

## apply 뒤에 할 것

1. **eks 루트** (EKS 담당): `terraform.tfvars` 의 `image_bucket_name` 에 버킷 이름을 넣고 plan · apply → EKS 앱 Pod 에 읽기 · 쓰기 · 삭제 권한
2. **manifests** (앱 담당): `overlays/eks` · `overlays/onprem` 의 `S3_BUCKET=<s3_bucket>` 을 버킷 이름으로 · `UPLOAD_ENABLED=true`
3. **team04-onprem-app 키** (EKS 담당, 강사 문의): 이 버킷 ARN 으로 권한 범위 확인
4. 확인: 두 환경에서 사진 올리기 → 다른 환경에서 같은 사진 조회

## 정리

`terraform destroy` 전에 버킷을 비웁니다 (버전까지). 버전이 켜져 있어 `aws s3 rm --recursive` 만으로는 이전 버전이 남습니다 — 콘솔 S3 > 버킷 > "비우기" 를 쓰거나 이전 버전을 함께 지웁니다.
