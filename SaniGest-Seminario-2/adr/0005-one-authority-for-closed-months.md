# 0005. company-service is the only authority for closed months

**Status:** accepted. Closing months is in use; fiscal years do not exist yet.

## Context

Once a month has been filed, its documents must not change. This affects sales, purchases, payments and, later, journal entries and payroll,
which are in different services. company-service already closes and reopens months, with permission, a reason and a history.

Accounting also closes fiscal years. It would be easy to give it its own closed months, and then a month could be open in one place and closed
in another.

## Decision

- company-service keeps the closed months and is the only one that changes them (`GetMonthClosing`, `CloseMonth`, `ReopenMonth`).
- The other services receive the closing date with the permission check they already make, and `ClosedMonths`
  (`libraries/grpc-communication`) rejects anything dated in a closed month.
- accounting-service adds fiscal years and the year-end entry. It does not add a second way to close a month.

## Consequences

- One action closes the month for every service.
- It costs no extra call, and nothing is saved if company-service does not answer.
- The check and the saving are not one transaction: a document saved in the same instant as the closing can get in.
- A new service that saves dated documents has to check `ClosedMonths`. Forgetting it would leave a way to change a closed month.
- Reopening a month reopens it for everybody.
