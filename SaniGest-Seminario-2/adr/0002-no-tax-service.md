# 0002. No separate tax service for now

**Status:** accepted.

## Context

The DGII's reports come from documents that belong to different services. Sales (607), voided numbers (608) and the NCF sequences are in
billing-service; purchases (606) and withholdings on suppliers are in purchasing-service. The IT-1 needs both.

A tax service would need a copy of all those documents, or would have to ask for them each time. Today there is only one country, with one set
of rules.

## Decision

- Each report is computed in the service that owns its documents.
- When a report needs several services, each one returns its part already calculated and the gateway offers all of them under one address. The
  IT-1 works this way: `It1GatewayController` offers the sales and the purchases, and the screen adds them up
  (`src/services/reports/it1.ts` in the frontend).
- Which months are closed and which reports were filed is in company-service.

## Consequences

- A report always agrees with its documents: there is no copy that can be out of date.
- The tax rules are in two services. What both need goes in a library (`libraries/validation`), not copied.
- A report that joins services needs all of them working.
- The last sum of the IT-1 is made on the screen, so an integration that needs the whole IT-1 would have to repeat it.

**Review when** a second country is chosen: its rules would then have to live apart from those of the Dominican Republic.
