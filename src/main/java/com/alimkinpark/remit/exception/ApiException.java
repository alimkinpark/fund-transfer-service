package com.alimkinpark.remit.exception;

import com.alimkinpark.remit.exception.ApiErrorCode;
import com.alimkinpark.remit.exception.ApiException;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final ApiErrorCode code;
    private final String detail;

    public ApiException(HttpStatus status, ApiErrorCode code, String detail) {
        super(detail);
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public ApiErrorCode getCode() {
        return code;
    }

    public String getDetail() {
        return detail;
    }
}
