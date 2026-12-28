import { useState } from 'react'
import { Link } from 'react-router'
import { useGetCustomerBalancesQuery, useGetReceivablesQuery } from '@/features/receivables/api/receivablesApi'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import type { ReceivableSummary } from '@/features/receivables/model/types'
import { useGetSalesQuery } from '@/features/sales/api/salesApi'
import { useSalesAccess } from '@/features/sales/model/salesAccess'
import { PAYMENT_CONDITION_LABELS, type Sale } from '@/features/sales/model/types'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import record from '@/shared/components/record.module.css'
import { RecordField } from '@/shared/components/RecordTabs'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, DataTable, Pagination, type Column } from '@/shared/ui'

const PAGE_SIZE = 10
export const NO_SALES_ACCESS = 'No tienes acceso a las ventas.'
export const NO_RECEIVABLES_ACCESS = 'No tienes acceso a Cuentas por cobrar.'
export const NO_INVOICES = 'Este cliente aún no tiene facturas emitidas.'
export const NO_ACCOUNTS = 'Este cliente aún no tiene facturas a crédito.'
export const PAYMENTS_TEXT = 'Los cobros se registran en Cuentas por cobrar. Abre una factura en Estado de cuenta para ver los suyos.'
export const BALANCE_ERROR = 'No disponible'

type Customer = { companyId: number; customerId: string }

/** Lo que debe el cliente en facturas emitidas a crédito. Solo se dibuja con `RECEIVABLES_READ`. */
export function CustomerBalanceField({ companyId, customerId }: Customer) {
  const { canRead } = useReceivablesAccess()
  const { data, isError } = useGetCustomerBalancesQuery(
    { companyId, customerIds: [customerId] }, { skip: !canRead, refetchOnMountOrArgChange: true })
  if (!canRead) return null
  const balance = data?.[0]?.outstandingBalance
  return <RecordField label="Balance pendiente" value={balance ? formatMoney(balance) : isError ? BALANCE_ERROR : 'Cargando…'} />
}

/** Facturas emitidas del cliente, de contado y a crédito. */
export function CustomerInvoices(customer: Customer) {
  const { canRead } = useSalesAccess()
  return <div className={record.wide}>{canRead ? <Invoices {...customer} /> : <Alert variant="info">{NO_SALES_ACCESS}</Alert>}</div>
}

function Invoices({ companyId, customerId }: Customer) {
  const { canOpenInvoice } = useSalesAccess()
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetSalesQuery(
    { companyId, customerId, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=invoices` }
  const columns: readonly Column<Sale>[] = [
    { key: 'number', header: 'Factura', render: (s) => (canOpenInvoice ? <Link to={`/invoices/${s.invoiceId}`} state={from}>{s.number}</Link> : s.number) },
    { key: 'date', header: 'Fecha', render: (s) => formatBusinessDate(s.issueDate) },
    { key: 'condition', header: 'Condición', render: (s) => PAYMENT_CONDITION_LABELS[s.paymentCondition] },
    { key: 'total', header: 'Total', align: 'end', render: (s) => formatMoney(s.total) },
    { key: 'balance', header: 'Saldo', align: 'end', render: (s) => formatMoney(s.balance) },
    { key: 'status', header: 'Estado', render: (s) => <LedgerStatusBadge paymentStatus={s.paymentStatus} daysOverdue={0} annulled={isAnnulled(s)} /> },
  ]
  return (
    <DataTable caption="Facturas del cliente" columns={columns} rows={data?.items} rowKey={(s) => s.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_INVOICES}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}

/** Balance y facturas a crédito del cliente, también las ya pagadas. */
export function CustomerStatement(customer: Customer) {
  const { canRead } = useReceivablesAccess()
  if (!canRead) return <div className={record.wide}><Alert variant="info">{NO_RECEIVABLES_ACCESS}</Alert></div>
  return (
    <>
      <CustomerBalanceField {...customer} />
      <div className={record.wide}><Accounts {...customer} /></div>
    </>
  )
}

function Accounts({ companyId, customerId }: Customer) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetReceivablesQuery(
    { companyId, customerId, includePaid: true, sort: '-dueDate', page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=statement` }
  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'number', header: 'Factura', render: (r) => <Link to={`/receivables/${r.invoiceId}`} state={from}>{r.invoiceNumber}</Link> },
    { key: 'issueDate', header: 'Emisión', render: (r) => formatBusinessDate(r.issueDate) },
    { key: 'dueDate', header: 'Vencimiento', render: (r) => formatBusinessDate(r.dueDate) },
    { key: 'total', header: 'Total', align: 'end', render: (r) => formatMoney(r.total) },
    { key: 'collected', header: 'Cobrado', align: 'end', render: (r) => formatMoney(r.collected) },
    { key: 'balance', header: 'Saldo', align: 'end', render: (r) => formatMoney(r.balance) },
    { key: 'status', header: 'Estado', render: (r) => <LedgerStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} annulled={isAnnulled(r)} /> },
  ]
  return (
    <DataTable caption="Facturas a crédito" columns={columns} rows={data?.items} rowKey={(r) => r.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_ACCOUNTS}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
