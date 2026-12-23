# 로컬 · VM 에서 돌려 보기

AWS 가 열리기 전(11/30 이전)에 앱이 DB 에 붙고 API 가 도는지 확인하는 방법.
실제 구조에서는 DB 가 AWS 의 RDS 하나이고, 이 문서의 MySQL 은 임시 대용품임 (ADR-001).

## 필요한 것
- Java 21 (jar 로 실행할 때) 또는 Docker (이미지로 실행할 때)
- Docker + Docker Compose (MySQL · Redis 를 띄울 때)

## 1. MySQL · Redis 띄우기
```bash
cp .env.example .env      # 값(<…>)을 채움
docker compose up -d
docker compose ps         # mysql · redis 가 healthy 인지 확인
```

## 2. 앱 실행 — 방법 A : jar (추천)
```bash
./gradlew bootJar
set -a; source .env; set +a
java -jar build/libs/omwomeok-api-0.0.1-SNAPSHOT.jar
```

## 2. 앱 실행 — 방법 B : Docker 이미지
```bash
docker build -t omwomeok-api:local .
docker run --rm --network host --env-file .env omwomeok-api:local
```
`--network host` 는 컨테이너가 VM 의 127.0.0.1 로 MySQL · Redis 에 접속하게 함.

## 3. 확인
```bash
curl -i http://127.0.0.1:8080/health     # 200 {"status":"UP"} : DB 연결 포함
curl -s http://127.0.0.1:8080/version    # {"servedEnv":"local", ...}
```
- `/health` 가 503 이면 DB 에 못 붙은 것 : `DB_URL` · `DB_PASSWORD` 와 `docker compose ps` 확인
- 앱이 뜨자마자 종료되면 `JWT_SECRET` 이 32바이트 미만이거나 비어 있는 경우가 많음

## 4. 시험용 데이터 (SEED_ENABLED=true 일 때 처음 한 번 채워짐)
| 계정 | 역할 |
|---|---|
| `admin@example.com` | 관리자 |
| `owner1@example.com` · `owner2@example.com` | 사장 (식당 3곳에 연결) |
| `customer@example.com` | 고객 |

비밀번호는 모두 `.env` 의 `SEED_PASSWORD`. 식당 3곳 · 오늘부터 14일의 슬롯(11~20시, 자리 4)이 함께 생김.
```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/auth/login -H 'Content-Type: application/json' \
  -d "{\"email\":\"customer@example.com\",\"password\":\"$SEED_PASSWORD\"}" | python3 -c 'import sys,json;print(json.load(sys.stdin)["accessToken"])')
curl -s http://127.0.0.1:8080/restaurants
curl -s "http://127.0.0.1:8080/restaurants/1/slots?date=$(date +%F)"
```

## 정리
```bash
docker compose down        # 컨테이너만 삭제 (데이터는 유지)
docker compose down -v     # 데이터까지 삭제
```
