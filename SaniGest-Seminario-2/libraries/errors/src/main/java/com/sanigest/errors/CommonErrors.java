package com.sanigest.errors;

/**
 * Errores que comparten todos los servicios, con un único texto por situación. Centralizarlos evita que dos
 * servicios respondan distinto ante el mismo caso (lo que permitiría deducir en qué servicio o paso falló la
 * identidad) y mantiene los mensajes aptos para el cliente en un solo lugar.
 * <p>
 * Los errores propios de un dominio (p. ej. el estado de una invitación) se quedan en su servicio.
 */
public final class CommonErrors {

    public static final String AUTHENTICATION_REQUIRED = "Se requiere autenticación";
    public static final String INVALID_IDENTITY = "Identidad inválida";
    public static final String EMAIL_NOT_VERIFIED = "Debes verificar tu correo electrónico";
    public static final String ACCOUNT_INACTIVE = "La cuenta no se encuentra activa";
    public static final String INVALID_COMPANY_ID = "Identificador de empresa inválido";
    /** Mismo texto que enmascara {@link ErrorMapper#toGrpc} para {@link ErrorCode#INTERNAL}. */
    public static final String INTERNAL_ERROR = "Error interno del servidor";

    private CommonErrors() {}

    public static ServiceException authenticationRequired() {
        return new ServiceException(ErrorCode.UNAUTHENTICATED, AUTHENTICATION_REQUIRED);
    }

    public static ServiceException invalidIdentity() {
        return new ServiceException(ErrorCode.UNAUTHENTICATED, INVALID_IDENTITY);
    }

    public static ServiceException emailNotVerified() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, EMAIL_NOT_VERIFIED);
    }

    public static ServiceException accountInactive() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, ACCOUNT_INACTIVE);
    }

    public static ServiceException invalidCompanyId() {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_COMPANY_ID);
    }

    public static ServiceException internal() {
        return new ServiceException(ErrorCode.INTERNAL, INTERNAL_ERROR);
    }
}
