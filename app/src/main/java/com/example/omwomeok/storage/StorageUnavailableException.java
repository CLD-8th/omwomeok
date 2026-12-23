package com.example.omwomeok.storage;

/** S3 에 닿지 못함. 사용자에게는 "잠시 후 다시 업로드" 로 안내함 (ADR-004). */
public class StorageUnavailableException extends RuntimeException {

    public StorageUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
