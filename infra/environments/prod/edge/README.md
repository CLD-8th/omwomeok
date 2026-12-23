# edge 루트 — HTTPS 입구 · 점검 페이지 (ADR-008)

CloudFront 기본 주소 (`*.cloudfront.net`) → ALB (hybrid 루트). ALB 가 502 · 503 · 504 를 내면 CloudFront 가 S3 의 점검 페이지를 503 으로 보여 준다.

| 리소스 | 이름 | 비고 |
|---|---|---|
| S3 | `<s3_bucket>` | 비공개 · CloudFront (OAC) 만 읽음 · `maintenance/index.html` |
| CloudFront | `team04-prod-site` | 앱 전체 캐시 안 함 · `/maintenance/*` 만 캐시 · 오류 응답 5초 · 기본 인증서로 HTTPS |

- 도메인 (`omwomeok.<base_domain>`) 은 아직 없다. 공용 Hosted Zone 이 `Protected` 라 학생 권한으로 레코드를 만들 수 없다 (<guard_policy> · Boundary). 강사가 레코드를 만들어 주면 ACM 인증서 (us-east-1) 와 `aliases` 를 더한다.
- ALB · 대상 그룹 · 경보 · 전환 Lambda 는 바꾸지 않는다. ALB 는 이름 (`team04-prod-alb`) 으로 찾는다.
- CloudFront → ALB 는 HTTP 80 (ALB 에 인증서가 없음). 사용자 → CloudFront 는 HTTPS.
- 밤 종료 · 아침 시작 절차에 추가할 것은 없다 (요청이 없으면 비용이 거의 없음).
- 접속 주소는 `terraform output site_url` 로 확인한다 (문서 · 화면에는 `<cloudfront_url>` 로 적는다).

```bash
cd environments/prod/edge
export AWS_PROFILE=team04
terraform init -backend-config=backend.hcl
terraform plan -var aws_account_id=$ACC -var owner_student_id=<owner_id> -var team_tag=34 -out edge.tfplan
```
