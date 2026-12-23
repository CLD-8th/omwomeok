package com.example.omwomeok.storage;

import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** 사진 파일 응답 공통 (식당 사진 · 후기 사진). 같은 주소의 내용은 바뀌지 않으므로 브라우저가 하루 캐시해도 됨. */
public final class ImageResponses {

    private ImageResponses() {
    }

    public static ResponseEntity<byte[]> of(ImageStorage.StoredImage image) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .header("X-Content-Type-Options", "nosniff")
                .body(image.bytes());
    }
}
