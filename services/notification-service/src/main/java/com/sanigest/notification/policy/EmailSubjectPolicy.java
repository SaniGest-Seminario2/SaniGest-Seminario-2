package com.sanigest.notification.policy;

import java.util.regex.Pattern;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;

/**
 * Política del asunto de correo. Es texto plano (nunca HTML) y puede contener datos no confiables (p. ej. el nombre de
 * la empresa), así que se <b>rechaza</b> (no se sanea) cualquier asunto que:
 * <ul>
 *   <li>contenga caracteres de control ({@code \p{Cc}}: CR, LF, TAB, NUL, NEL…), separadores de línea o párrafo
 *       Unicode ({@code U+2028}, {@code U+2029}) o controles bidireccionales ({@code U+202A–U+202E},
 *       {@code U+2066–U+2069}): evitan la inyección de cabeceras SMTP y la suplantación visual;</li>
 *   <li>esté vacío o supere {@value #MAX_LENGTH} caracteres.</li>
 * </ul>
 * Rechazar en lugar de sanear evita enviar un asunto distinto del previsto. El asunto solo alimenta la cabecera
 * {@code Subject}; From, Reply-To, CC, BCC y demás cabeceras nunca salen de datos del evento.
 */
public final class EmailSubjectPolicy {

    public static final int MAX_LENGTH = 200;

    private static final Pattern FORBIDDEN = Pattern.compile("[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]");

    private EmailSubjectPolicy() {}

    /** @throws NotificationRenderingException {@link RenderingFailure#INVALID_EMAIL_SUBJECT}, sin el asunto en el mensaje */
    public static String requireSafe(String subject) {
        if (subject == null || subject.isBlank() || subject.length() > MAX_LENGTH || FORBIDDEN.matcher(subject).find()) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_EMAIL_SUBJECT);
        }
        return subject.strip();
    }

    /** {@code true} si {@code value} no contiene ningún carácter prohibido en un asunto. */
    public static boolean isSafeFragment(String value) {
        return value != null && !FORBIDDEN.matcher(value).find();
    }
}
