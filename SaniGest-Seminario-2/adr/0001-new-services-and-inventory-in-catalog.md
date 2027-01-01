# 0001. New services for accounting, payroll and documents; inventory stays in catalog-service

**Status:** accepted. document-service exists; accounting-service and payroll-service do not yet.

## Context

SaniGest grows from invoicing and purchases to accounting, payroll, inventory and documents. Each new area can be a service of its own or a
package inside an existing one. A service gives isolation, but it also adds a database, a contract, a deployment and remote calls.

- Product lists filter and sort by stock. With stock in another service, every list would need a remote call or a copy of the stock.
- Payroll holds the most sensitive data of a company: salaries, bank accounts and identity documents.
- Accounting listens to several services, and nobody has to wait for it to sell or buy.
- Making a PDF uses a lot of memory and processor, and other libraries.

## Decision

- **accounting-service**, **payroll-service** and **document-service** are new services.
- **Inventory** is a package inside catalog-service, `com.sanigest.catalog.inventory`, with its own tables and gRPC service. The rest of
  catalog-service only uses it through the interfaces of its root, and `ArchitectureTest` checks it.

## Consequences

- Product lists read the stock in the same query.
- A failure or an overload in documents, accounting or payroll does not stop sales.
- catalog-service has two responsibilities. The boundary of the package keeps them apart, and it is what would make a split possible.
- Each new service needs memory. The production server is already close to its limit (O1 in `TODO.md`).

**Review if** inventory needs to scale, be deployed or be protected differently from the catalog.
