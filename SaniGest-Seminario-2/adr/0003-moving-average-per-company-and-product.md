# 0003. Inventory is valued at the perpetual moving average, per company and product

**Status:** accepted and in use.

## Context

Each sale needs the cost of what was sold, for the profit and for the accounting. The same product is bought at different prices and can be in
several warehouses.

- **FIFO** keeps the cost of each purchase apart. It is exact, but harder to explain and to correct when a document arrives late.
- An **average per warehouse** would change the cost of a product when it is moved, without anything having been bought.
- A **periodic** valuation only knows the cost at the end of the month.

## Decision

- The cost is a **moving average**, recalculated each time something comes in (`InventoryValue`).
- There is **one average per company and product**, the same in all its warehouses.
- Units and value change together and only through `StockLedger`, which also writes the history.

Example: 10 units at 100.00 and 10 more at 120.00 give an average of 110.00. Selling 5 costs 550.00 and leaves 15 units worth 1,650.00.

## Consequences

- A transfer between warehouses does not change the cost or the company's value.
- The balance by warehouse shows units but no value, because the cost is that of the whole company.
- Lots and serial numbers say which unit went out, but do not change its cost.
- Editing the cost in a product's record does not change what its stock is worth. That is done with a revaluation, which leaves a record.
- If a company sells without stock, the sale uses the last known cost, and the difference goes to the cost of sales when the goods arrive.
