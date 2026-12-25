package com.sanigest.company.enums;

/** Estado de una suscripción en un instante. No se persiste: lo calcula {@code CompanySubscription.status}. */
public enum SubscriptionStatus {
    TRIAL,
    ACTIVE,
    /** Venció sin pago; durante la gracia todo sigue funcionando. */
    PAST_DUE,
    READ_ONLY,
    /** El propietario canceló la renovación y el periodo pagado terminó. */
    CANCELED,
    /** La suspendió SaniGest: no se arregla pagando. */
    SUSPENDED;

    public boolean blocksWrites() {
        return this == READ_ONLY || this == CANCELED || this == SUSPENDED;
    }
}
