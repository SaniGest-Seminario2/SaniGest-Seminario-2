package com.sanigest.billing.dtos.view;

/** @param included whether the plan allows importing and reconciling; what is already reconciled can always be queried */
public record ReconciliationView(Reconciliation reconciliation, boolean included) {}
