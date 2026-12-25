package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.CashCollection;
import com.sanigest.billing.entity.CashSession;

import java.util.List;

/** Turno con sus cobros, del más reciente al más antiguo. */
public record CashSessionDetail(CashSession session, List<CashCollection> collections) {}
