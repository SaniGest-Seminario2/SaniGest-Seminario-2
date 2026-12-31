import { useLocation, useParams, useSearchParams } from 'react-router'
import { useWarehouses } from '@/features/warehouses/model/useWarehouses'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { withheldIndicators } from '@/features/shared-ledger/model/withholding'
import { useCashPaymentItems } from '@/features/shared-ledger/useCashPaymentItems'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, Tabs, type Column } from '@/shared/ui'
import { useGetPurchaseQuery } from '@/features/purchases/api/purchasesApi'
import { formatBusinessDate, trimPercent } from '@/features/purchases/model/mappers'
import { usePurchasesAccess } from '@/features/access/purchasesAccess'
import { ADDED_TAXES } from '@/features/shared-ledger/model/addedTaxes'
import { translator, type DocumentTranslator, type Translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/shared/i18n/usePrintTranslator'
import { ITBIS_PARTS } from '@/features/purchases/model/taxes'
import { subtractMoney, toCents } from '@/features/purchases/model/totals'
import { netTotal, noteIndicators } from '@/features/purchases/model/supplierNotes'
import type { PurchaseDetail, PurchaseLine } from '@/features/purchases/model/types'
import { Receptions } from '@/features/purchases/PurchaseReceptions'
import { PurchasesGuard } from '@/features/purchases/PurchasesGuard'
import { PURCHASES_TITLE } from '@/features/purchases/model/texts'
import { PurchaseStatusBadge } from '@/features/purchases/PurchaseStatusBadge'
import { PurchasePayments } from '@/features/payables/PurchasePayments'
import { PurchaseNotes } from '@/features/purchases/SupplierNotesTab'
import styles from '@/features/purchases/PurchaseDetailPage.module.css'

const common = translator('common')
const t = translator('purchases')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'detail', label: t('detail') },
  { id: 'receptions', label: t('receptions') },
  { id: 'payments', label: t('payments') },
  { id: 'notes', label: t('supplierNotes') },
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

function PurchaseCard({ purchase: p, listPath }: { purchase: PurchaseDetail; listPath: string }) {
  const doc = usePrintTranslator('documents')
  const printed = usePrintTranslator('purchases')
  const { updatableTypes } = usePurchasesAccess()
  const { pathname, state } = useLocation()
  const [params] = useSearchParams()
  const from: FromList = { from: listPath }
  // Only product purchases are received: an expense or an asset does not move stock.
  const tabs = TABS.filter(({ id }) => id !== 'receptions' || p.type === 'PURCHASE')
  const tab = tabs.find(({ id }) => id === params.get('tab'))?.id ?? 'detail'
  const isDraft = p.status === 'DRAFT'
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{p.number} · {p.supplierName}</h2>
      </div>
      <div className={styles.status}>
        <PurchaseStatusBadge status={p.status} paymentStatus={p.paymentStatus} t={printed} />
        {isDraft && <span>{printed('draftNote')}</span>}
      </div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(p.total) },
        ...noteIndicators(p, doc),
        { label: doc('paid'), value: formatMoney(subtractMoney(netTotal(p), p.balance)) },
        ...withheldIndicators(p, doc),
        { label: doc('outstanding'), value: formatMoney(p.balance) },
      ]} />
      <div className={styles.screenOnly}>
        <Tabs label={t('operationTabs')} variant="pills" items={tabs.map(({ id, label }, index) => ({
          to: index === 0 ? pathname : `?tab=${id}`, label, active: id === tab, replace: true, state,
        }))}>
          <div className={styles.content}><TabContent tab={tab} purchase={p} /></div>
        </Tabs>
      </div>
      {/* When printing the detail always comes out, whichever tab is open. */}
      {tab !== 'detail' && <div className={styles.printOnly}><Detail purchase={p} /></div>}
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
        {isDraft && updatableTypes.includes(p.type) && <LinkButton variant="primary" to={`/purchases/${p.id}/edit`} state={from}>{common('edit')}</LinkButton>}
      </div>
    </Panel>
  )
}

function TabContent({ tab, purchase }: { tab: TabId; purchase: PurchaseDetail }) {
  switch (tab) {
    case 'detail': return <Detail purchase={purchase} />
    case 'receptions': return <Receptions purchase={purchase} />
    case 'payments': return <PurchasePayments purchase={purchase} />
    case 'notes': return <PurchaseNotes purchase={purchase} />
  }
}

const lineColumns = (doc: DocumentTranslator, t: Translator<'purchases'>): readonly Column<PurchaseLine>[] => [
  { key: 'item', header: t('item'), render: (l) => l.productName ?? l.description },
  { key: 'quantity', header: doc('quantity'), align: 'end', render: (l) => formatQuantity(l.quantity) },
  { key: 'unitCost', header: t('unitCost'), align: 'end', render: (l) => formatMoney(l.unitCost) },
  { key: 'discount', header: doc('discount'), align: 'end', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (l) => formatMoney(l.itbis) },
  { key: 'total', header: doc('total'), align: 'end', render: (l) => formatMoney(l.total) },
]

function Detail({ purchase: p }: { purchase: PurchaseDetail }) {
  const doc = usePrintTranslator('documents')
  const t = usePrintTranslator('purchases')
  const inventory = usePrintTranslator('inventory')
  const paymentItems = useCashPaymentItems(p, doc)
  const { several, nameOf } = useWarehouses(p.companyId)
  return (
    <>
      <DetailList empty={doc('noData')} items={[
        { label: t('operationType'), value: t(`type_${p.type}`) },
        { label: doc('supplier'), value: p.supplierName },
        { label: doc('documentDate'), value: formatBusinessDate(p.documentDate) },
        { label: doc('supplierInvoice'), value: p.supplierInvoiceNumber },
        { label: doc('receiptType'), value: t(`receipt_${p.receiptType}`) },
        { label: doc('ncfLabel'), value: p.ncf },
        { label: t('costType'), value: t(`cost_${p.costType}`) },
        ...ITBIS_PARTS.filter(({ name }) => toCents(p.taxes[name]) > 0n)
          .map(({ name }) => ({ label: t(`itbisPart_${name}`), value: formatMoney(p.taxes[name]) })),
        { label: doc('paymentCondition'), value: doc(`condition_${p.paymentCondition}`) },
        ...paymentItems,
        ...(p.dueDate ? [{ label: doc('due'), value: formatBusinessDate(p.dueDate) }] : []),
        ...(p.type === 'PURCHASE' ? [
          { label: t('reception'), value: p.receptionStatus && t(`reception_${p.receptionStatus}`) },
          ...(several && p.warehouseId ? [{ label: inventory('goodsTo'), value: nameOf(p.warehouseId) }] : []),
          ...(p.warehouse ? [{ label: t('warehouse'), value: p.warehouse }] : []),
        ] : []),
        ...(p.type === 'ASSET' ? [{ label: t('assetCategory'), value: p.assetCategory && t(`asset_${p.assetCategory}`) }] : []),
        ...(p.expense ? [
          { label: t('expenseCategory'), value: t(`expense_${p.expense.category}`) },
          { label: doc('concept'), value: p.expense.concept },
        ] : []),
        { label: doc('remarks'), value: p.notes },
      ]} />
      {p.lines.length > 0 && (
        <div className={styles.lines}>
          <DataTable caption={doc('lineItems')} columns={lineColumns(doc, t)} rows={p.lines} rowKey={(l) => String(p.lines.indexOf(l))} />
        </div>
      )}
      <dl className={styles.totals} aria-label={doc('totals')}>
        <div><dt>{doc('subtotal')}</dt><dd>{formatMoney(p.subtotal)}</dd></div>
        <div><dt>{doc('discounts')}</dt><dd>{formatMoney(p.discount)}</dd></div>
        {/* A product purchase is always goods: separating them would say nothing new. */}
        {p.type !== 'PURCHASE' && (
          <>
            <div><dt>{t('goodsNet')}</dt><dd>{formatMoney(p.goodsAmount)}</dd></div>
            <div><dt>{t('servicesNet')}</dt><dd>{formatMoney(p.servicesAmount)}</dd></div>
          </>
        )}
        <div><dt>ITBIS</dt><dd>{formatMoney(p.itbis)}</dd></div>
        {ADDED_TAXES.filter(({ name }) => toCents(p.taxes[name]) > 0n)
          .map(({ name }) => <div key={name}><dt>{doc(`tax_${name}`)}</dt><dd>{formatMoney(p.taxes[name])}</dd></div>)}
        <div className={styles.total}><dt>{doc('total')}</dt><dd>{formatMoney(p.total)}</dd></div>
      </dl>
    </>
  )
}
