package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.Arrays;
import java.util.Map;

/** Rules of a movement's supporting document: PDF, PNG or JPEG up to 5 MB, checked by its content and not by its name. */
public final class SupportPolicy {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_FILE_NAME = 150;
    static final String TYPES = "Debe ser un PDF, PNG o JPEG";
    static final String MISMATCH = "El contenido no corresponde a un PDF, PNG o JPEG válido";

    /** First bytes of each accepted type. */
    private static final Map<String, byte[]> SIGNATURES = Map.of(
        "application/pdf", new byte[] {'%', 'P', 'D', 'F', '-'},
        "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
        "image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

    private SupportPolicy() {}

    /** Only the name, without folders or control characters; {@code null} if nothing is left. */
    public static String cleanName(String value) {
        String name = value.substring(Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\')) + 1)
            .replaceAll("[\\p{Cntrl}\\p{Cf}]", "").strip();
        return name.isEmpty() ? null : name;
    }

    public static void validate(AttachSupportCommand c, ValidationErrors errors) {
        if (c.fileName() == null) errors.reject("fileName", PaymentPolicy.REQUIRED);
        else if (c.fileName().length() > MAX_FILE_NAME) {
            errors.reject("fileName", "Debe tener como máximo " + MAX_FILE_NAME + " caracteres");
        }
        byte[] signature = SIGNATURES.get(c.contentType());
        if (signature == null) errors.reject("contentType", TYPES);
        if (c.content().length == 0) errors.reject("content", "El archivo está vacío");
        else if (c.content().length > MAX_BYTES) errors.reject("content", "El archivo supera el máximo de 5 MB");
        else if (signature != null && !startsWith(c.content(), signature)) errors.reject("content", MISMATCH);
    }

    private static boolean startsWith(byte[] content, byte[] signature) {
        return content.length >= signature.length
            && Arrays.equals(content, 0, signature.length, signature, 0, signature.length);
    }
}
