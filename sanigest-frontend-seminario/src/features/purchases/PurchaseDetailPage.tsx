import { useLocation, useParams, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { withheldIndicators } from '@/features/shared-ledger/model/withholding'
import { useCashPaymentItems } from '@/features/shared-ledger/useCashPaymentItems'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, Tabs, type Column } from '@/shared/ui'
import { useGetPurchaseQuery } from './api/purchasesApi'
import { formatBusinessDate, trimPercent } from './model/mappers'
import { usePurchasesAccess } from './model/purchasesAccess'
import { ADDED_TAXES } from '@/features/shared-ledger/model/addedTaxes'
import { ITBIS_PARTS } from './model/taxes'
import { subtractMoney, toCents } from './model/totals'
import { netTotal, noteIndicators } from './model/supplierNotes'
import {
  ASSET_CATEGORY_LABELS, COST_TYPE_LABELS, EXPENSE_CATEGORY_LABELS, PAYMENT_CONDITION_LABELS, PURCHASE_TYPE_LABELS, RECEIPT_TYPE_LABELS,
  RECEPTION_STATUS_LABELS, type PurchaseDetail, type PurchaseLine,
} from './model/types'
import { Receptions } from './PurchaseReceptions'
import { PurchasesGuard } from './PurchasesGuard'
import { PURCHASES_DESCRIPTION, PURCHASES_TITLE } from './PurchasesListPage'
import { PurchaseStatusBadge } from './PurchaseStatusBadge'
import { DOCUMENTS_TEXT, Payments } from './PurchaseTabs'
import { PurchaseNotes } from './SupplierNotesTab'
import styles from './PurchaseDetailPage.module.css'

/** Valores de `?tab=`; el primero es el que se abre por defecto y no aparece en la URL. */
const TABS = [
  { id: 'detail', label: 'Detalle' },
  { id: 'receptions', label: 'Recepciones' },
  { id: 'payments', label: 'Pagos' },
  { id: 'notes', label: 'Notas del proveedor' },
  { id: 'documents', label: 'Documentos' },
] as const
type TabId = (typeof TABS)[number]['id']

export function PurchaseDetailRoute() {
  const { purchaseId = '' } = useParams()
  return <PurchasesGuard need="read"><PurchaseDetailPage key={purchaseId} id={purchaseId} /></PurchasesGuard>
}

/** `#ficha-compra` de la maqueta. Los importes son los que devuelve el servidor. */
function PurchaseDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/purchases')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetPurchaseQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <div className={styles.screenOnly}>
        <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION} />
      </div>
      {saved && <Alert variant="success">Operación guardada</Alert>}
      {data && !error
        ? <PurchaseCard purchase={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Esta operación no existe o ya no está disponible." />}
    </>
  )
}

function PurchaseCard({ purchase: p, listPath }: { purchase: PurchaseDetail; listPath: string }) {
  const { updatableTypes } = usePurchasesAccess()
  const { pathname, state } = useLocation()
  const [params] = useSearchParams()
  const from: FromList = { from: listPath }
  // Solo las compras de productos se reciben: un gasto o un activo no mueve existencias.
  const tabs = TABS.filter((t) => t.id !== 'receptions' || p.type === 'PURCHASE')
  const tab = tabs.find((t) => t.id === params.get('tab'))?.id ?? 'detail'
  const isDraft = p.status === 'DRAFT'
  return (
    <Panel as="article" className={styles.panel}>
      <div className={styles.header}>
        <h2>{p.number} · {p.supplierName}</h2>
        <LinkButton to={listPath} className={styles.screenOnly}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}>
        <PurchaseStatusBadge status={p.status} paymentStatus={p.paymentStatus} />
        {isDraft && <span>Este borrador aún no genera obligaciones ni cuenta en los indicadores.</span>}
      </div>
      <Indicators items={[
        { label: 'Total', value: formatMoney(p.total) },
        ...noteIndicators(p),
        { label: 'Pagado', value: formatMoney(subtractMoney(netTotal(p), p.balance)) },
        ...withheldIndicators(p),
        { label: 'Pendiente', value: formatMoney(p.balance) },
      ]} />
      <div className={styles.screenOnly}>
        <Tabs label="Ficha de la operación" variant="pills" items={tabs.map((t, index) => ({
          to: index === 0 ? pathname : `?tab=${t.id}`, label: t.label, active: t.id === tab, replace: true, state,
        }))}>
          <div className={styles.content}><TabContent tab={tab} purchase={p} /></div>
        </Tabs>
      </div>
      {/* Al imprimir siempre sale el detalle, sea cual sea la pestaña abierta. */}
      {tab !== 'detail' && <div className={styles.printOnly}><Detail purchase={p} /></div>}
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>Imprimir</Button>
        {isDraft && updatableTypes.includes(p.type) && <LinkButton variant="primary" to={`/purchases/${p.id}/edit`} state={from}>Editar</LinkButton>}
      </div>
    </Panel>
  )
}

function TabContent({ tab, purchase }: { tab: TabId; purchase: PurchaseDetail }) {
  switch (tab) {
    case 'detail': return <Detail purchase={purchase} />
    case 'receptions': return <Receptions purchase={purchase} />
    case 'payments': return <Payments purchase={purchase} />
    case 'notes': return <PurchaseNotes purchase={purchase} />
    case 'documents': return <p>{DOCUMENTS_TEXT}</p>
  }
}

const LINE_COLUMNS: readonly Column<PurchaseLine>[] = [
  { key: 'item', header: 'Artículo', render: (l) => l.productName ?? l.description },
  { key: 'quantity', header: 'Cantidad', render: (l) => formatQuantity(l.quantity) },
  { key: 'unitCost', header: 'Costo unitario', render: (l) => formatMoney(l.unitCost) },
  { key: 'discount', header: 'Descuento', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', render: (l) => formatMoney(l.itbis) },
  { key: 'total', header: 'Total', render: (l) => formatMoney(l.total) },
]

function Detail({ purchase: p }: { purchase: PurchaseDetail }) {
  const paymentItems = useCashPaymentItems(p)
  return (
    <>
      <DetailList items={[
        { label: 'Tipo de operación', value: PURCHASE_TYPE_LABELS[p.type] },
        { label: 'Proveedor', value: p.supplierName },
        { label: 'Fecha del documento', value: formatBusinessDate(p.documentDate) },
        { label: 'Factura del proveedor', value: p.supplierInvoiceNumber },
        { label: 'Tipo de comprobante', value: RECEIPT_TYPE_LABELS[p.receiptType] },
        { label: 'NCF o e-NCF', value: p.ncf },
        { label: 'Tipo de gasto (DGII)', value: COST_TYPE_LABELS[p.costType] },
        ...ITBIS_PARTS.filter((t) => toCents(p.taxes[t.name]) > 0n).map((t) => ({ label: t.label, value: formatMoney(p.taxes[t.name]) })),
        { label: 'Condición de pago', value: PAYMENT_CONDITION_LABELS[p.paymentCondition] },
        ...paymentItems,
        ...(p.dueDate ? [{ label: 'Vencimiento', value: formatBusinessDate(p.dueDate) }] : []),
        ...(p.type === 'PURCHASE' ? [
          { label: 'Recepción', value: p.receptionStatus && RECEPTION_STATUS_LABELS[p.receptionStatus] },
          { label: 'Almacén', value: p.warehouse },
        ] : []),
        ...(p.type === 'ASSET' ? [{ label: 'Categoría del activo', value: p.assetCategory && ASSET_CATEGORY_LABELS[p.assetCategory] }] : []),
        ...(p.expense ? [
          { label: 'Categoría del gasto', value: EXPENSE_CATEGORY_LABELS[p.expense.category] },
          { label: 'Concepto', value: p.expense.concept },
        ] : []),
        { label: 'Observaciones', value: p.notes },
      ]} />
      {p.lines.length > 0 && (
        <div className={styles.lines}>
          <DataTable caption="Artículos" columns={LINE_COLUMNS} rows={p.lines} rowKey={(l) => String(p.lines.indexOf(l))} />
        </div>
      )}
      <dl className={styles.totals} aria-label="Totales">
        <div><dt>Subtotal</dt><dd>{formatMoney(p.subtotal)}</dd></div>
        <div><dt>Descuentos</dt><dd>{formatMoney(p.discount)}</dd></div>
        {/* Una compra de productos son siempre bienes: separarlos no diría nada nuevo. */}
        {p.type !== 'PURCHASE' && (
          <>
            <div><dt>Bienes sin ITBIS</dt><dd>{formatMoney(p.goodsAmount)}</dd></div>
            <div><dt>Servicios sin ITBIS</dt><dd>{formatMoney(p.servicesAmount)}</dd></div>
          </>
        )}
        <div><dt>ITBIS</dt><dd>{formatMoney(p.itbis)}</dd></div>
        {ADDED_TAXES.filter((t) => toCents(p.taxes[t.name]) > 0n).map((t) => <div key={t.name}><dt>{t.label}</dt><dd>{formatMoney(p.taxes[t.name])}</dd></div>)}
        <div className={styles.total}><dt>Total</dt><dd>{formatMoney(p.total)}</dd></div>
      </dl>
    </>
  )
}
