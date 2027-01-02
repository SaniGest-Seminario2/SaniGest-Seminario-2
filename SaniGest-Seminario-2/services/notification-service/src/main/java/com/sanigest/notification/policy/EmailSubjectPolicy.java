package com.sanigest.notification.policy;

import java.util.regex.Pattern;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;

/**
 * Email subject policy. It is plain text (never HTML) and may contain untrusted data (e.g. the company's name), so any
 * subject is <b>rejected</b> (not sanitized) that:
 * <ul>
 *   <li>contains control characters ({@code \p{Cc}}: CR, LF, TAB, NUL, NEL…), Unicode line or paragraph
 *       separators ({@code U+2028}, {@code U+2029}) or bidirectional controls ({@code U+202A–U+202E},
 *       {@code U+2066–U+2069}): they prevent SMTP header injection and visual spoofing;</li>
 *   <li>is empty or exceeds {@value #MAX_LENGTH} characters.</li>
 * </ul>
 * Rejecting instead of sanitizing avoids sending a subject other than the intended one. The subject only feeds the
 * {@code Subject} header; From, Reply-To, CC, BCC and other headers never come from the event's data.
 */
public final class EmailSubjectPolicy {

    public static final int MAX_LENGTH = 200;

    private static final Pattern FORBIDDEN = Pattern.compile("[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]");

    private EmailSubjectPolicy() {}

    /** @throws NotificationRenderingException {@link RenderingFailure#INVALID_EMAIL_SUBJECT}, without the subject in the message */
    public static String requireSafe(String subject) {
        if (subject == null || subject.isBlank() || subject.length() > MAX_LENGTH || FORBIDDEN.matcher(subject).find()) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_EMAIL_SUBJECT);
        }
        return subject.strip();
    }

    /** {@code true} if {@code value} contains no character forbidden in a subject. */
    public static boolean isSafeFragment(String value) {
        return value != null && !FORBIDDEN.matcher(value).find();
    }
}
