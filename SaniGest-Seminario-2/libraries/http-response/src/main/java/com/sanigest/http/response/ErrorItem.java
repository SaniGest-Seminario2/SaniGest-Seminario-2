package com.sanigest.http.response;

import java.util.Map;

/**
 * An error in the response, to show it in the user's language.
 *
 * @param field   field it refers to ({@code lines[0].quantity}), or {@code null}
 * @param code    fixed code of the message, or {@code null} if it is not in the catalog
 * @param params  the message's data, as text ({@code max → 150})
 * @param message the text in English, without the field: for whoever uses the API, not for the screen
 */
public record ErrorItem(String field, String code, Map<String, String> params, String message) {}
