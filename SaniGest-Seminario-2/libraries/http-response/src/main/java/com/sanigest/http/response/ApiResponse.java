package com.sanigest.http.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/** {@code errors} only goes in an error the user can correct: the same as {@code data}, with codes. */
public record ApiResponse<T>(boolean success, String message, T data,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<ErrorItem> errors) {

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data, null);
    }

    /**
     * @param message a title in English, or a code of the catalog (the request limit)
     * @param data    the errors with their codes, {@code "name: required"}; it goes out with their text
     */
    public static ApiResponse<Object> error(String message, Object data) {
        var title = message == null ? new ErrorItem(null, null, Map.of(), null) : ErrorCatalog.toItem(null, message);
        if (data instanceof String details) {
            var items = ErrorCatalog.describe(details);
            return new ApiResponse<>(false, title.message(), ErrorCatalog.joinMessages(items), items);
        }
        return new ApiResponse<>(false, title.message(), data, data != null || title.code() == null ? null : List.of(title));
    }
}
