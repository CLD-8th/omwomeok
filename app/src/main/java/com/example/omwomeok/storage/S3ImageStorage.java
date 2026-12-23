package com.example.omwomeok.storage;

import java.net.URI;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * S3 API 로 사진을 저장 · 조회함 (ADR-004 B안 : 두 환경 모두 같은 S3 버킷 하나).
 * - S3_ENDPOINT 는 비워 둠 → AWS S3 기본 주소 (값을 넣는 것은 S3 호환 저장소로 시험할 때만)
 * - EKS : S3_ACCESS_KEY · S3_SECRET_KEY 비움 → AWS 기본 자격 증명 (Pod Identity)
 * - 온프레미스 : Pod Identity 가 없어 team04-onprem-app 키를 S3_ACCESS_KEY · S3_SECRET_KEY 로 받음 (Secret 으로 주입)
 *   AWS_ACCESS_KEY_ID 가 아니라 전용 변수로 받는 이유 : 사진 저장소 접근에만 쓰이도록 범위를 드러냄
 *   (Rule Book "액세스 키는 용도대로만 씀").
 */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "s3", matchIfMissing = true)
class S3ImageStorage implements ImageStorage, DisposableBean {

    private final S3Client s3;
    private final String bucket;

    S3ImageStorage(@Value("${app.storage.endpoint:}") String endpoint,
            @Value("${app.storage.region:ap-northeast-2}") String region,
            @Value("${app.storage.bucket:}") String bucket,
            @Value("${app.storage.access-key:}") String accessKey,
            @Value("${app.storage.secret-key:}") String secretKey) {
        var builder = S3Client.builder().region(Region.of(region));
        if (!accessKey.isBlank() && !secretKey.isBlank()) {
            builder.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)));
        }
        if (!endpoint.isBlank()) {
            // S3 호환 저장소로 시험할 때 : 버킷을 경로에 넣는 방식(path-style)으로 접속
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
        }
        this.s3 = builder.build();
        this.bucket = bucket;
    }

    @Override
    public void put(String key, byte[] bytes, String contentType) {
        try {
            s3.putObject(r -> r.bucket(bucket()).key(key).contentType(contentType), RequestBody.fromBytes(bytes));
        } catch (SdkException e) {
            throw new StorageUnavailableException("이미지 저장소에 쓰지 못했습니다.", e);
        }
    }

    @Override
    public StoredImage get(String key) {
        try {
            var object = s3.getObjectAsBytes(r -> r.bucket(bucket()).key(key));
            return new StoredImage(object.asByteArray(), object.response().contentType());
        } catch (NoSuchKeyException e) {
            return null;
        } catch (SdkException e) {
            throw new StorageUnavailableException("이미지 저장소에서 읽지 못했습니다.", e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            s3.deleteObject(r -> r.bucket(bucket()).key(key));
        } catch (SdkException e) {
            throw new StorageUnavailableException("이미지 저장소에서 지우지 못했습니다.", e);
        }
    }

    private String bucket() {
        if (bucket.isBlank()) {
            throw new StorageUnavailableException("S3_BUCKET 이 설정되지 않았습니다.", null);
        }
        return bucket;
    }

    @Override
    public void destroy() {
        s3.close();
    }
}
