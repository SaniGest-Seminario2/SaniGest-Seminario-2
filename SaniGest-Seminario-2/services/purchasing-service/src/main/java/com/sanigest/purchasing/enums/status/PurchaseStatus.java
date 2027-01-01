package com.sanigest.purchasing.enums.status;

/**
 * Status of the document: a draft can be edited; a registered one is immutable (it will be corrected with credit notes or
 * voids). {@code OPENING_BALANCE} is not a SaniGest purchase: it is what the company already owed. It is only a payable;
 * the purchases, the 606 and everything that reads registered documents filter by {@code REGISTERED} and do not see it.
 */
public enum PurchaseStatus {
    DRAFT, REGISTERED, OPENING_BALANCE
}
