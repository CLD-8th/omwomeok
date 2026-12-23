package com.example.omwomeok.storage;

/**
 * 사진 파일을 두는 곳 (ADR-004 B안). 두 환경 모두 같은 S3 버킷 하나를 씀 · 자격 증명만 다름 (EKS 는 Pod Identity, 온프레미스는 team04-onprem-app 키).
 * 저장소에 닿지 못하면 {@link StorageUnavailableException} 을 던짐.
 */
public interface ImageStorage {

    void put(String key, byte[] bytes, String contentType);

    /** 없는 키면 null. */
    StoredImage get(String key);

    void delete(String key);

    record StoredImage(byte[] bytes, String contentType) {
    }
}
