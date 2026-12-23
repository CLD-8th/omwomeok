# omwomeok-app

동네 식당 예약 서비스 「오늘뭐먹지」(omwomeok)의 백엔드 API 애플리케이션입니다.
온프레미스가 멈춰도 EKS가 5분 안에 이어받아 예약이 끊기지 않는 것을 목표로 합니다.

## 역할
- Spring Boot 기반 REST API
- 온프레미스(평상시)와 EKS(장애 시)에서 같은 이미지로 실행됩니다.
- Pod에 상태가 없습니다. 로그인은 JWT 토큰이라 어느 쪽 Pod가 받아도 같은 키(`JWT_SECRET`)로 검증되고, 사진은 두 환경이 함께 쓰는 S3 버킷 하나에 있습니다 (ADR-004 B안).
- 중복 예약 방지: 조건부 `UPDATE slot SET reserved = reserved + 1 WHERE id = ? AND reserved < capacity` + hold INSERT를 한 트랜잭션으로 처리, 영향 행 0이면 마감. 재시도 중복은 멱등성 키 유니크 제약으로 막음 (ADR-010)

## 구성
```
app/
├─ src/                      # 애플리케이션 코드 (auth · restaurant · reservation · seed · system · config)
├─ docker-compose.yml        # 로컬 시험용 MySQL · Redis (AWS가 열리기 전의 임시 대용품)
├─ .env.example              # 환경 변수 예시 (실제 .env는 Git에 올리지 않음)
├─ LOCAL.md                  # 로컬 · VM에서 돌려 보는 방법
├─ build.gradle              # 빌드 설정 (Spring Boot, Java 21)
├─ settings.gradle           # 프로젝트 이름 omwomeok-api
├─ gradlew, gradle/wrapper/  # Gradle 래퍼
├─ Dockerfile                # 컨테이너 이미지 빌드
├─ .dockerignore
├─ .github/workflows/        # ci.yml (PR 테스트), deploy.yml (ECR 푸시 · manifest 태그 갱신), _test.yml
└─ README.md
```

## API
| ID | 엔드포인트 | 설명 | 상태 |
|---|---|---|---|
| FR-01 | `GET /restaurants?name=&category=` | 식당 목록·검색 | 구현 |
| FR-10 | `GET /restaurants/{id}` | 식당 상세 (사진 목록 `images` 포함) | 구현 |
| FR-02 | `GET /restaurants/{id}/slots?date=` | 예약 가능 시간 조회 (남은 자리 포함) | 구현 |
| FR-03 | `POST /reservations/hold` | 자리 임시 잡기 (5분, `Idempotency-Key` 헤더 필요) | 구현 |
| FR-04 | `POST /reservations` | 예약 확정 | 구현 |
| FR-05 | `DELETE /reservations/{id}` | 예약 취소 | 구현 |
| FR-06 | `GET /me/reservations` | 내 예약 조회 | 구현 |
| FR-07 | `GET /owner/reservations?date=` | 사장 예약 현황 | 구현 |
| FR-11 | `PATCH /owner/reservations/{id}/status` | 방문·노쇼 처리 | 구현 |
| FR-09 | `POST /auth/login` | 로그인 (토큰 발급, 고객·사장·관리자 구분) | 구현 |
| FR-19 | `POST /auth/signup` | 회원 가입 (고객 전용 · 사장·관리자 계정은 시드 데이터로 미리 등록) | 구현 |
| FR-14 | `POST /owner/restaurants/{id}/slots` | 예약 오픈 (날짜·시간·좌석 수) | 구현 |
| FR-15 | `POST /owner/restaurants/{id}/images` | 식당 사진 등록 (multipart `file`, JPEG·PNG·WebP, 5MB, 식당당 10장) · 사진은 `GET /restaurants/{id}/images/{imageId}` | 구현 |
| FR-18 | `POST /admin/restaurants` | 관리자가 식당 등록 (이름·종류·영업시간, 사장 계정 `ownerId` 연결) | 구현 |
| FR-08 | `GET /health` | ALB 헬스체크 (DB 연결 포함) | 구현 |
| FR-12 | `GET /version` | 버전과 처리 환경(onprem/eks) 표시, 전환 시연용 | 구현 |
| FR-13 | `GET /actuator/prometheus` | Prometheus 지표 (내부 전용, 8081 포트 · deployment의 `metrics` 포트) | 구현 |
| FR-16 (선택) | `POST /reviews` · `GET /restaurants/{id}/reviews` | 후기 작성 (multipart `reservationId`·`rating`·`content`, 사진 `image`는 선택) · 조회 (최신순) · 사진은 `GET /restaurants/{id}/reviews/{reviewId}/image` | 구현 |
| FR-17 (선택) | `GET /roulette?category=&date=` | 남은 자리가 있는 식당 하나를 무작위로 골라 그 날의 예약 가능 시간(`slots[].id`)과 함께 돌려줌 → 바로 `POST /reservations/hold` | 구현 |

### 사용자와 권한
| 사용자 | 설명 | 쓸 수 있는 경로 |
|---|---|---|
| 고객 | 식당을 찾아 예약하는 일반 사용자 | `/reservations/**`, `/me/**`, `/reviews` (식당 · 슬롯 · 사진 · 후기 조회와 룰렛은 로그인 없이 가능) |
| 사장 | 식당을 운영하며 예약을 받는 사용자 | `/owner/**` (자기 식당만) |
| 관리자 | 서비스 운영자 | `/admin/**` |

사장 · 관리자 계정은 가입으로 만들 수 없고 미리 등록합니다 (FR-19). 로컬에서는 시험용 데이터(`SEED_ENABLED=true`)가 계정 · 식당 · 슬롯을 채웁니다.

### 예약 규칙
- 슬롯 한 칸은 1시간이고, 식당 영업시간 안의 정각만 열 수 있습니다. 예약은 오늘부터 14일 안의 날짜만 열 수 있고 같은 시간은 두 번 열 수 없습니다.
- `POST /reservations/hold`는 `Idempotency-Key` 헤더가 필요합니다. 처음이면 `201`, 같은 키로 다시 보내면 `200`과 기존 결과를 돌려주고 자리는 한 번만 차감됩니다. 남은 자리가 없으면 `409 SOLD_OUT`입니다.
- 임시로 잡은 자리는 5분 안에 확정해야 하고, 지나면 스케줄러(`FOR UPDATE SKIP LOCKED`)가 지우고 자리를 되돌립니다.
- 확정은 `hold_id` 유니크로 같은 hold를 두 번 확정하지 않습니다. 취소는 자리를 한 번만 돌려주고, 예약 시간이 지나면 취소할 수 없습니다.

### 사진 · 후기 · 룰렛 규칙
- 사진 형식은 파일 앞부분(매직 바이트)으로 판단합니다. 이름이나 `Content-Type`이 그림이어도 내용이 JPEG·PNG·WebP가 아니면 `415 UNSUPPORTED_IMAGE`입니다. 5MB를 넘으면 `413 FILE_TOO_LARGE`입니다.
- `UPLOAD_ENABLED=false`면 사진 올리기가 `503 UPLOAD_DISABLED`입니다. 사진 보기는 됩니다. 저장소(S3)에 닿지 못하면 `503 STORAGE_UNAVAILABLE`로 "잠시 후 다시"를 안내하고, DB에는 기록하지 않습니다 (ADR-004).
- 후기는 내 예약 중 방문 완료(`VISITED`)인 것에만, 예약 한 건에 하나만 쓸 수 있습니다 (`409 NOT_VISITED` · `409 REVIEW_EXISTS`). 사진을 올릴 수 없는 때에도 사진 없는 후기는 쓸 수 있습니다.
- 룰렛은 날짜를 주지 않으면 오늘이고, 오늘이면 이미 시작한 시간은 뺍니다. 후보가 없으면 `404 NO_CANDIDATE`입니다.

## 성능·정합성 목표
| 항목 | 목표 |
|---|---|
| 요청량 | 평소 초당 10건, 피크 초당 100건 (10분 지속) |
| 응답 시간 | p95 500ms 이하 (제안) |
| 동시성 | 같은 시간대 예약이 자리 수를 넘지 않음 (중복 예약 0건) |

## 실행 환경 변수
| 이름 | 설명 | 예시 |
|---|---|---|
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | RDS MySQL 접속 정보 (Kubernetes Secret으로 주입) (`DB_USER` / `DB_PASSWORD`는 ExternalSecret이 만들고, `DB_URL`은 비밀로 줄지 ConfigMap으로 줄지 팀 결정) | `<db_url>` |
| `JWT_TTL_MINUTES` | 로그인 토큰 유효 시간 | `60` |
| `BOOKING_WINDOW_DAYS` | 예약을 열 수 있는 날짜 범위 (오늘부터 N일) | `14` |
| `HOLD_CLEANUP_ENABLED` / `HOLD_CLEANUP_INTERVAL_MS` | 만료된 임시 예약을 정리하는 스케줄러 켜기 · 주기 | `true` / `30000` |
| `JPA_DDL_AUTO` | 테이블 자동 생성 방식 (두 클러스터가 동시에 새 버전으로 뜨는 경우의 정책은 팀 결정) | `update` |
| `SEED_ENABLED` / `SEED_PASSWORD` | 시험용 계정 · 식당 · 슬롯을 처음 한 번 채움 (로컬 시험 때만, 가짜 데이터) | `false` / - |
| `REDIS_HOST` | 지금은 쓰지 않음. 측정해 보니 캐시 없이도 충분해서 캐시를 두지 않기로 바꿨고 (ADR-007 변경, 12/21) 매니페스트에서도 뺐음. 앱 설정에 Redis 항목이 남아 있지만 실제로 읽는 코드는 없음 | (넣지 않음) |
| `S3_BUCKET` / `S3_ENDPOINT` | 사진 버킷 (두 환경 공용, ADR-004 B안). `S3_ENDPOINT`는 비워 두면 AWS S3 기본 주소 (S3 호환 저장소로 시험할 때만 넣음) | `<s3_bucket>` / (비움) |
| `UPLOAD_ENABLED` | 사진 올리기 허용 여부 (두 환경 모두 `true` · 전환 중에도 EKS가 올림, 설정하지 않으면 `false`) | `true` |
| `STORAGE_TYPE` | 사진 저장소 종류. `s3`(기본) · `memory`(테스트·로컬 전용, 앱을 끄면 사라짐) | `s3` |
| `S3_ACCESS_KEY` / `S3_SECRET_KEY` | 온프레미스 S3 접속 키 (`team04-onprem-app`, Secret으로 주입 · Pod Identity가 없어서). EKS는 비워 두고 Pod Identity(`team04-prod-pod-omwomeok-api`)로 S3를 읽고 씀 | - |
| `SERVED_ENV` | 처리 환경 이름, `/version` 응답에 표시 | `onprem` / `eks` |
| `JWT_SECRET` | 로그인 토큰 서명 키 (Secret으로 주입) | - |
| `HOLD_TTL_MINUTES` | 예약 임시 확보 유지 시간 | `5` |

> 비밀번호와 키는 코드나 Git에 넣지 않습니다. Secrets Manager의 값을 External Secrets Operator가 Kubernetes Secret으로 만들어 주입합니다 (ADR-009). 온프레미스는 읽기 전용 최소 권한 키로 읽습니다 (키 Secret을 만드는 방식은 12/04 전 확정).

## 사진 저장소 (ADR-004 B안, 11/30)
- 두 환경(온프레미스 · EKS)이 같은 S3 버킷 하나에 저장하고 읽습니다. 복제가 없어 전환해도 잃는 사진이 없습니다 (사진 RPO 0).
- 전환 중에도 EKS가 사진을 올릴 수 있습니다 (`UPLOAD_ENABLED=true`).
- 자격 증명만 다릅니다: EKS는 Pod Identity, 온프레미스는 `team04-onprem-app` 키 (팀 사진 버킷 하나에 한정).
- S3에 닿지 못하면 `503 STORAGE_UNAVAILABLE`로 "잠시 후 다시"를 안내합니다. 예약 기능에는 영향이 없습니다.

## 로컬에서 돌려 보기
MySQL · Redis를 띄우고 앱을 실행하는 방법은 [LOCAL.md](LOCAL.md)에 있습니다. 로컬 MySQL은 AWS가 열리기 전의 임시 대용품이고, 실제 구조에서는 DB가 AWS의 RDS 하나이며 온프레미스 앱은 터널로 접속합니다 (ADR-001).

## 빌드와 실행
```bash
./gradlew build                            # 빌드
docker build -t team04/omwomeok .       # 이미지 빌드
docker run -p 8080:8080 --env-file .env team04/omwomeok
```
※ jar 이름은 `omwomeok-api-<버전>.jar`이고 `Dockerfile`은 패턴으로 복사함. 이미지를 만들 때 `--build-arg APP_VERSION=<커밋 앞 7자리>`를 주면 `/version`이 그 값을 보여 줌 (기본값 `0.0.1-SNAPSHOT`).
※ 컨테이너 시간대는 KST(`ENV TZ=Asia/Seoul`)입니다. 예약 시간 지남 · 취소 가능 · "오늘" 판단을 모두 앱의 현재 시각(`LocalDateTime.now()`)으로 하므로, 이미지 기본값(UTC)이면 9시간 어긋납니다.

## CI
- PR (`ci.yml`) : 테스트
- main (`deploy.yml`) : 테스트 → 이미지 빌드 · ECR 푸시 → manifest `base/kustomization.yaml`의 이미지 태그 한 곳 갱신 (두 overlay가 같은 태그를 물려받음)
- 이미지 태그는 커밋 앞 7자리입니다. ECR은 `IMMUTABLE`이라 같은 태그를 다시 올릴 수 없으므로, 같은 커밋을 다시 실행하면 이미 있는 이미지를 그대로 쓰고 빌드 · 푸시를 건너뜁니다.

## 이미지 저장소
ECR `team04/omwomeok`

## 담당
- 앱 담당: FR 전체
- 앱 담당 + 온프레미스 담당: FR-12(`/version`), FR-13(지표 수집)


- 배포 확인 2026-12-08