package com.sanigest.http.response;

import java.util.Map;

/**
 * Un error de la respuesta, para mostrarlo en el idioma del usuario.
 *
 * @param field   campo al que se refiere ({@code lines[0].quantity}), o {@code null}
 * @param code    código fijo del mensaje, o {@code null} si no está en el catálogo
 * @param params  datos del mensaje, como texto ({@code max → 150})
 * @param message el mensaje en español, sin el campo
 */
public record ErrorItem(String field, String code, Map<String, String> params, String message) {}
