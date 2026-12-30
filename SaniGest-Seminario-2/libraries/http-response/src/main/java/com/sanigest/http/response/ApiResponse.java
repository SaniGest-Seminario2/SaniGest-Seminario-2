package com.sanigest.http.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code errors} only goes in an error the user can correct: the same as {@code data}, with codes. */
public record ApiResponse<T>(boolean success, String message, T data,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<ErrorItem> errors) {

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data, null);
    }

    public static <T> ApiResponse<T> error(String message, T data) {
        return new ApiResponse<>(false, message, data, errors(message, data));
    }

    /** Without detail, the message itself may be the catalog one (the request limit). */
    private static List<ErrorItem> errors(String message, Object data) {
        if (data instanceof String details) return ErrorCatalog.describe(details);
        if (data != null || message == null) return null;
        var item = ErrorCatalog.item(null, message);
        return item.code() == null ? null : List.of(item);
    }
}
