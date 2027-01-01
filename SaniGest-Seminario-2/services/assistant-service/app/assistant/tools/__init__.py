"""Tools the model can request. They are all queries; none modifies data.

Rules:
- Each tool declares the permissions it requires. The model only gets the ones the user can use, and the service that
  owns the data checks again on every call.
- The company and the identity come from ``Caller``; they are not arguments of the model.
- Results are built field by field: the service's whole response is never copied. National IDs, RNCs, emails, phone
  numbers, addresses, notes, bank references and movement concepts (free text) do not go out to the AI provider.
- Totals, differences and percentages are calculated here or in the service, not in the model.
- Without ``SALES_READ`` nobody can reconstruct the sales: ``buscar_facturas`` only accepts an invoice or a customer,
  without dates or totals, and ``cuentas_por_cobrar`` offers neither the paid ones nor what was collected in a period.
"""
