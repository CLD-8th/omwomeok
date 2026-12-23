package com.example.omwomeok.common;

import org.springframework.http.HttpStatus;

/** 컨트롤러 밖으로 던지면 GlobalExceptionHandler 가 상태 코드와 JSON 본문으로 바꿔 줌. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
