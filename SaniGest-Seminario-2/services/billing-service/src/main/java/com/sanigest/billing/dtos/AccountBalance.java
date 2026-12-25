package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.MoneyAccount;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Saldo de una cuenta al empezar y al terminar un período. Ambos son {@code null} si no tiene saldo de partida o si este
 * es posterior al período. Si es posterior solo al primer día, {@code opening} es el de partida: así
 * {@code closing - opening} son siempre los movimientos contados.
 */
public record AccountBalance(MoneyAccount account, BigDecimal opening, BigDecimal closing) {

    /** Suma de las cuentas con saldo; {@code null} si ninguna lo tiene. */
    public static BigDecimal total(List<AccountBalance> balances, Function<AccountBalance, BigDecimal> value) {
        return balances.stream().map(value).filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null);
    }
}
