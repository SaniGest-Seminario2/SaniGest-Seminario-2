import { useLocation, useParams, useSearchParams } from 'react-router'
import { RecordHistory } from '@/components/audit/RecordHistory'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { withheldIndicators } from '@/services/shared-ledger/withholding'
import { useCashPaymentItems } from '@/hooks/shared-ledger/useCashPaymentItems'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, Tabs, type Column } from '@/components/ui'
import { useGetPurchaseQuery } from '@/apis/purchases/purchasesApi'
import { formatBusinessDate, trimPercent } from '@/services/purchases/purchaseMappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { ADDED_TAXES } from '@/services/shared-ledger/addedTaxes'
import { translator, type DocumentTranslator, type Translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { ITBIS_PARTS } from '@/services/purchases/purchaseTaxes'
import { subtractMoney, toCents } from '@/services/purchases/purchaseTotals'
import { unitText } from '@/services/products/units'
import { netTotal, noteIndicators } from '@/services/purchases/supplierNotes'
import type { PurchaseDetail, PurchaseLine } from '@/types/purchases'
import { ReceptionList } from '@/components/purchases/PurchaseReceptions'
import { PurchasesGuard } from '@/components/purchases/PurchasesGuard'
import { PURCHASES_TITLE } from '@/constants/purchases'
import { PurchaseStatusBadge } from '@/components/purchases/PurchaseStatusBadge'
import { PurchasePayments } from '@/components/payables/PurchasePayments'
import { PurchaseNotes } from '@/components/purchases/SupplierNotesTab'
import styles from './PurchaseDetailPage.module.css'

const common = translator('common')
const t = translator('purchases')
const audit = translator('audit')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'detail', label: t('detail') },
  { id: 'receptions', label: t('receptions') },
  { id: 'payments', label: t('payments') },
  { id: 'notes', label: t('supplierNotes') },
  { id: 'audit', label: audit('history') },
] as const
type TabId = (typeof TABS)[number]['id']

export function PurchaseDetailRoute() {
  const { purchaseId = '' } = useParams()
  return <PurchasesGuard need="read"><PurchaseDetailPage key={purchaseId} id={purchaseId} /></PurchasesGuard>
}

/** `#ficha-compra` of the mockup. The amounts are the ones the server returns. */
function PurchaseDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/purchases')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetPurchaseQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <div className={styles.screenOnly}>
        <PageHeader nested title={PURCHASES_TITLE} />
      </div>
      {saved && <Alert variant="success">{t('saved')}</Alert>}
      {data && !error
        ? <PurchaseCard purchase={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />}
    </>
  )
}

function PurchaseCard({ purchase, listPath }: { purchase: PurchaseDetail; listPath: string }) {
  const doc = usePrintTranslator('documents')
  const printed = usePrintTranslator('purchases')
  const { updatableTypes } = usePurchasesAccess()
  const canReadAudit = usePermission('AUDIT_READ')
  const { pathname, state } = useLocation()
  const [params] = useSearchParams()
  const from: FromList = { from: listPath }
  // Only product purchases are received: an expense or an asset does not move stock.
  const visible: Readonly<Record<TabId, boolean>> = {
    detail: true, receptions: purchase.type === 'PURCHASE', payments: true, notes: true, audit: canReadAudit,
  }
  const tabs = TABS.filter(({ id }) => visible[id])
  const tab = tabs.find(({ id }) => id === params.get('tab'))?.id ?? 'detail'
  const isDraft = purchase.status === 'DRAFT'
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{purchase.number} · {purchase.supplierName}</h2>
      </div>
      <div className={styles.status}>
        <PurchaseStatusBadge status={purchase.status} paymentStatus={purchase.paymentStatus} t={printed} />
        {isDraft && <span>{printed('draftNote')}</span>}
      </div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(purchase.total) },
        ...noteIndicators(purchase, doc),
        { label: doc('paid'), value: formatMoney(subtractMoney(netTotal(purchase), purchase.balance)) },
        ...withheldIndicators(purchase, doc),
        { label: doc('outstanding'), value: formatMoney(purchase.balance) },
      ]} />
      <div className={styles.screenOnly}>
        <Tabs label={t('operationTabs')} variant="pills" items={tabs.map(({ id, label }, index) => ({
          to: index === 0 ? pathname : `?tab=${id}`, label, active: id === tab, replace: true, state,
        }))}>
          <div className={styles.content}><TabContent tab={tab} purchase={purchase} /></div>
        </Tabs>
      </div>
      {/* When printing the detail always comes out, whichever tab is open. */}
      {tab !== 'detail' && <div className={styles.printOnly}><PurchaseDetailContent purchase={purchase} /></div>}
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
        {isDraft && updatableTypes.includes(purchase.type) && <LinkButton variant="primary" to={`/purchases/${purchase.id}/edit`} state={from}>{common('edit')}</LinkButton>}
      </div>
    </Panel>
  )
}

function TabContent({ tab, purchase }: { tab: TabId; purchase: PurchaseDetail }) {
  switch (tab) {
    case 'detail': return <PurchaseDetailContent purchase={purchase} />
    case 'receptions': return <ReceptionList purchase={purchase} />
    case 'payments': return <PurchasePayments purchase={purchase} />
    case 'notes': return <PurchaseNotes purchase={purchase} />
    case 'audit': return <RecordHistory companyId={purchase.companyId} documentType="PURCHASE" documentId={purchase.id} />
  }
}

const lineColumns = (doc: DocumentTranslator, t: Translator<'purchases'>): readonly Column<PurchaseLine>[] => [
  { key: 'item', header: t('item'), render: (line) => line.productName ?? line.description },
  { key: 'quantity', header: doc('quantity'), align: 'end', render: (line) => formatQuantity(line.quantity) },
  { key: 'unit', header: doc('unit'), render: (line) => (line.unit ? unitText(doc, line.unit, line.unitFactor) : '—') },
  { key: 'unitCost', header: t('unitCost'), align: 'end', render: (line) => formatMoney(line.unitCost) },
  { key: 'discount', header: doc('discount'), align: 'end', render: (line) => `${trimPercent(line.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (line) => formatMoney(line.itbis) },
  { key: 'total', header: doc('total'), align: 'end', render: (line) => formatMoney(line.total) },
]

function PurchaseDetailContent({ purchase }: { purchase: PurchaseDetail }) {
  const doc = usePrintTranslator('documents')
  const t = usePrintTranslator('purchases')
  const inventory = usePrintTranslator('inventory')
  const paymentItems = useCashPaymentItems(purchase)
  const { several, nameOf } = useWarehouses(purchase.companyId)
  return (
    <>
      <DetailList empty={doc('noData')} items={[
        { label: t('operationType'), value: t(`type_${purchase.type}`) },
        { label: doc('supplier'), value: purchase.supplierName },
        { label: doc('documentDate'), value: formatBusinessDate(purchase.documentDate) },
        { label: doc('supplierInvoice'), value: purchase.supplierInvoiceNumber },
        { label: doc('receiptType'), value: t(`receipt_${purchase.receiptType}`) },
        { label: doc('ncfLabel'), value: purchase.ncf },
        { label: t('costType'), value: t(`cost_${purchase.costType}`) },
        ...ITBIS_PARTS.filter(({ name }) => toCents(purchase.taxes[name]) > 0n)
          .map(({ name }) => ({ label: t(`itbisPart_${name}`), value: formatMoney(purchase.taxes[name]) })),
        { label: doc('paymentCondition'), value: doc(`condition_${purchase.paymentCondition}`) },
        ...paymentItems,
        ...(purchase.dueDate ? [{ label: doc('due'), value: formatBusinessDate(purchase.dueDate) }] : []),
        ...(purchase.type === 'PURCHASE' ? [
          { label: t('reception'), value: purchase.receptionStatus && t(`reception_${purchase.receptionStatus}`) },
          ...(several && purchase.warehouseId ? [{ label: inventory('goodsTo'), value: nameOf(purchase.warehouseId) }] : []),
          ...(purchase.warehouse ? [{ label: t('warehouse'), value: purchase.warehouse }] : []),
        ] : []),
        ...(purchase.type === 'ASSET' ? [{ label: t('assetCategory'), value: purchase.assetCategory && t(`asset_${purchase.assetCategory}`) }] : []),
        ...(purchase.expense ? [
          { label: t('expenseCategory'), value: t(`expense_${purchase.expense.category}`) },
          { label: doc('concept'), value: purchase.expense.concept },
        ] : []),
        { label: doc('remarks'), value: purchase.notes },
      ]} />
      {purchase.lines.length > 0 && (
        <div className={styles.lines}>
          <DataTable caption={doc('lineItems')} columns={lineColumns(doc, t)} rows={purchase.lines} rowKey={(line) => String(purchase.lines.indexOf(line))} />
        </div>
      )}
      <dl className={styles.totals} aria-label={doc('totals')}>
        <div><dt>{doc('subtotal')}</dt><dd>{formatMoney(purchase.subtotal)}</dd></div>
        <div><dt>{doc('discounts')}</dt><dd>{formatMoney(purchase.discount)}</dd></div>
        {/* A product purchase is always goods: separating them would say nothing new. */}
        {purchase.type !== 'PURCHASE' && (
          <>
            <div><dt>{t('goodsNet')}</dt><dd>{formatMoney(purchase.goodsAmount)}</dd></div>
            <div><dt>{t('servicesNet')}</dt><dd>{formatMoney(purchase.servicesAmount)}</dd></div>
          </>
        )}
        <div><dt>ITBIS</dt><dd>{formatMoney(purchase.itbis)}</dd></div>
        {ADDED_TAXES.filter(({ name }) => toCents(purchase.taxes[name]) > 0n)
          .map(({ name }) => <div key={name}><dt>{doc(`tax_${name}`)}</dt><dd>{formatMoney(purchase.taxes[name])}</dd></div>)}
        <div className={styles.total}><dt>{doc('total')}</dt><dd>{formatMoney(purchase.total)}</dd></div>
      </dl>
    </>
  )
}
