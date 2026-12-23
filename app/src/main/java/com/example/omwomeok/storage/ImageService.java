package com.example.omwomeok.storage;

import com.example.omwomeok.common.ApiException;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 사진 올리기 · 읽기의 공통 규칙 (FR-15 식당 사진 · FR-16 후기 사진).
 * - UPLOAD_ENABLED=false 면 올리기를 막음 (기본값 · 두 환경 모두 설정에서 true 로 켬, ADR-004 B안)
 * - 형식은 파일 앞부분(매직 바이트)으로 판단함 · 클라이언트가 보낸 Content-Type 은 믿지 않음
 * - 저장소 오류 때 다른 저장소로 우회하지 않고 503 으로 "잠시 후 다시 업로드" 를 안내함 (ADR-004)
 */
@Service
public class ImageService {

    private static final Logger log = LoggerFactory.getLogger(ImageService.class);

    private final ImageStorage storage;
    private final boolean uploadEnabled;
    private final long maxBytes;

    public ImageService(ImageStorage storage, @Value("${app.storage.upload-enabled:false}") boolean uploadEnabled,
            @Value("${app.storage.max-image-bytes:5242880}") long maxBytes) {
        this.storage = storage;
        this.uploadEnabled = uploadEnabled;
        this.maxBytes = maxBytes;
    }

    /** 올린 사진의 저장 위치(키)와 형식. */
    public record Uploaded(String key, String contentType) {
    }

    /** 올리기 전에 검사만 함 (DB 를 건드리기 전에 부르기 위함). 통과하면 사진 내용과 형식을 돌려줌. */
    public Checked check(MultipartFile file) {
        if (!uploadEnabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "UPLOAD_DISABLED",
                    "지금은 사진을 올릴 수 없습니다. 잠시 후 다시 시도해 주세요.");
        }
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "사진 파일이 비어 있습니다.");
        }
        if (file.getSize() > maxBytes) {
            throw tooLarge();
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNREADABLE_FILE", "사진 파일을 읽을 수 없습니다.");
        }
        String type = detectType(bytes);
        if (type == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_IMAGE",
                    "JPEG · PNG · WebP 사진만 올릴 수 있습니다.");
        }
        return new Checked(bytes, type);
    }

    public record Checked(byte[] bytes, String contentType) {
    }

    /** 검사한 사진을 prefix 아래에 겹치지 않는 이름으로 저장함. */
    public Uploaded store(String prefix, Checked image) {
        String key = prefix + "/" + UUID.randomUUID() + extension(image.contentType());
        try {
            storage.put(key, image.bytes(), image.contentType());
        } catch (StorageUnavailableException e) {
            log.warn("image upload failed key={}", key, e);
            throw unavailable();
        }
        return new Uploaded(key, image.contentType());
    }

    public ImageStorage.StoredImage load(String key) {
        try {
            return storage.get(key);
        } catch (StorageUnavailableException e) {
            log.warn("image read failed key={}", key, e);
            throw unavailable();
        }
    }

    /** DB 저장이 실패했을 때 올린 파일을 치움. 실패해도 요청은 그대로 실패로 끝냄 (남은 파일은 참조가 없어 보이지 않음). */
    public void deleteQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("orphan image left key={}", key, e);
        }
    }

    static String detectType(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return "image/png";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String extension(String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> "";
        };
    }

    public static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "사진은 5MB 까지 올릴 수 있습니다.");
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE",
                "사진 저장소에 잠시 문제가 있습니다. 잠시 후 다시 시도해 주세요.");
    }
}
