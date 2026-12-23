package com.tomato.common;

import java.util.Map;

public record ApiError(ErrorCode code, String message, Map<String, Object> details) {

    public static ApiError of(ErrorCode code, String message) {
        return new ApiError(code, message, null);
    }

    public static ApiError of(ErrorCode code, String message, Map<String, Object> details) {
        return new ApiError(code, message, details);
    }
}
