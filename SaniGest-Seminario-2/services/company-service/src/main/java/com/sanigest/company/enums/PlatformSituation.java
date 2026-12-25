package com.sanigest.company.enums;

/** Suscripciones que conviene revisar en el panel de plataforma. */
public enum PlatformSituation {
    /** La prueba termina en los próximos días. */
    TRIAL_ENDING,
    /** La tarjeta fue rechazada al renovar y sigue sin pagar. */
    RENEWAL_FAILED,
    /** Desactivó la renovación, aunque el periodo pagado no haya terminado. */
    CANCELLATION,
    /** Usa Pro sin costo, dado por SaniGest. */
    COMPLIMENTARY
}
