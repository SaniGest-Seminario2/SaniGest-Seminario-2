package com.sanigest.http.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** {@code errors} solo va en un error que el usuario puede corregir: lo mismo que {@code data}, con códigos. */
public record ApiResponse<T>(boolean success, String message, T data,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<ErrorItem> errors) {

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data, null);
    }

    public static <T> ApiResponse<T> error(String message, T data) {
        return new ApiResponse<>(false, message, data, errors(message, data));
    }

    /** Sin detalle, el propio mensaje puede ser el del catálogo (el límite de solicitudes). */
    private static List<ErrorItem> errors(String message, Object data) {
        if (data instanceof String details) return ErrorCatalog.describe(details);
        if (data != null || message == null) return null;
        var item = ErrorCatalog.item(null, message);
        return item.code() == null ? null : List.of(item);
    }
}
