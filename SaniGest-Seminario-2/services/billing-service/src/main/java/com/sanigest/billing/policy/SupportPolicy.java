package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.AttachSupportCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.Arrays;
import java.util.Map;

/** Reglas del soporte de un movimiento: PDF, PNG o JPEG de hasta 5 MB, comprobado por su contenido y no por el nombre. */
public final class SupportPolicy {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_FILE_NAME = 150;
    static final String TYPES = "Debe ser un PDF, PNG o JPEG";
    static final String MISMATCH = "El contenido no corresponde a un PDF, PNG o JPEG válido";

    /** Primeros bytes de cada tipo admitido. */
    private static final Map<String, byte[]> SIGNATURES = Map.of(
        "application/pdf", new byte[] {'%', 'P', 'D', 'F', '-'},
        "image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'},
        "image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

    private SupportPolicy() {}

    /** Solo el nombre, sin carpetas ni caracteres de control; {@code null} si no queda nada. */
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
