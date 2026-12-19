package com.sanigest.gateway.dtos;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

/**
 * Cuerpo REST de {@code POST /invitations/{invitationId}/accept}: solo el token, opcional ({@code {}} al aceptar
 * desde "mis invitaciones"; vacío es un error). La invitación sale de la ruta; el usuario, la empresa, el rol y los
 * estados los determina Company Service.
 * <p>
 * El token es un secreto:
 * <ul>
 *   <li>No es un record ni {@code Serializable}; {@link #toString()} lo oculta y no hay {@code equals}/{@code hashCode}
 *       que lo expongan en estructuras de depuración.</li>
 *   <li>Los mensajes de validación son fijos: nunca incluyen el valor rechazado.</li>
 *   <li>Se conserva exactamente como llegó: no se recorta ni se cambian mayúsculas.</li>
 * </ul>
 * El formato replica el de {@code InvitationTokenGenerator} (32 bytes en Base64 URL-safe sin relleno: 43 caracteres
 * {@code [A-Za-z0-9_-]}). Es una validación de forma; Company Service compara el token con su hash.
 */
public final class AcceptInvitationBody {

    public static final Set<String> ALLOWED_PROPERTIES = Set.of("token");
    public static final int TOKEN_LENGTH = 43;
    static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{" + TOKEN_LENGTH + "}";

    @Size(min = 1, message = "Es obligatorio")
    @Pattern(regexp = TOKEN_PATTERN, message = "formato inválido")
    private final String token;

    public AcceptInvitationBody(String token) {
        this.token = token;
    }

    /** El token original, o {@code null} si no se envió. Solo para construir la solicitud gRPC; nunca registrarlo. */
    public String token() {
        return token;
    }

    @Override
    public String toString() {
        return "AcceptInvitationBody[token=REDACTED]";
    }
}
