package com.example.omwomeok.storage;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 테스트 · 로컬 전용 저장소 (STORAGE_TYPE=memory). 앱을 끄면 사진이 사라짐 · 운영에서 쓰지 않음.
 * failing 을 켜면 저장소 장애를 흉내 냄 (ADR-004 의 "저장소 오류 시 업로드 보류" 시험용).
 */
@Component
@ConditionalOnProperty(name = "app.storage.type", havingValue = "memory")
public class InMemoryImageStorage implements ImageStorage {

    private final Map<String, StoredImage> objects = new ConcurrentHashMap<>();
    private volatile boolean failing;

    public void setFailing(boolean failing) {
        this.failing = failing;
    }

    public int size() {
        return objects.size();
    }

    @Override
    public void put(String key, byte[] bytes, String contentType) {
        check();
        objects.put(key, new StoredImage(bytes.clone(), contentType));
    }

    @Override
    public StoredImage get(String key) {
        check();
        return objects.get(key);
    }

    @Override
    public void delete(String key) {
        check();
        objects.remove(key);
    }

    private void check() {
        if (failing) {
            throw new StorageUnavailableException("시험용 저장소 장애", null);
        }
    }
}
