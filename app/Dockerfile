FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
# /version 이 보여 줄 앱 버전 · CI 가 커밋 SHA 앞 7자리를 넘김 (두 클러스터가 같은 버전인지 확인하는 용도)
ARG APP_VERSION=0.0.1-SNAPSHOT
COPY gradlew build.gradle settings.gradle ./
COPY gradle/ gradle/
COPY src/main/ src/main/
RUN chmod +x gradlew && ./gradlew --no-daemon bootJar -PappVersion=${APP_VERSION}

FROM eclipse-temurin:21-jre
WORKDIR /app
# 시간대 KST · 이미지 기본값은 UTC 라 LocalDateTime.now() 로 하는 "지난 시간" 판단이 9시간 어긋남 (두 클러스터가 같은 이미지라 함께 맞춰짐)
ENV TZ=Asia/Seoul
# jar 이름에 버전이 들어가므로 패턴으로 복사 (bootJar 는 jar 를 하나만 만듦)
COPY --from=build /workspace/build/libs/omwomeok-api-*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
