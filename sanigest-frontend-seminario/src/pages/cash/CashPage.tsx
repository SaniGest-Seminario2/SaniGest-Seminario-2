import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetReceivableQuery, useGetReceivablesQuery } from '@/apis/receivables/receivablesApi'
import type { ReceivableSummary } from '@/types/receivables'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel } from '@/components/common/ListPanel'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { subtractMoney } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { printSection } from '@/shared/lib/printSection'
import { Alert, Badge, Button, LinkButton, PageHeader, Panel, Spinner, type Column } from '@/components/ui'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import type { CashSession } from '@/types/cashSession'
import { useGetSessionQuery } from '@/apis/cash/cashApi'
import { CashDocuments } from '@/components/cash/CashDocuments'
import { CashGuard } from '@/components/cash/CashGuard'
import { CollectionEditor } from '@/components/cash/CollectionEditor'
import { ExtendDialog, type ExpiringSession } from '@/components/cash/ExtendDialog'
import { useCashAccess } from '@/hooks/access/cashAccess'
import { WARNING_MS } from '@/services/cash/sessionTime'
import {
  ALREADY_OPEN, ALREADY_PAID, CASH_DESCRIPTION, CASH_TITLE, CLOSE_LABEL, CLOSED_STATUS, CLOSING_TITLE, collectedMessage,
  COUNT_FIRST, COUNT_LABEL, EXPIRED_NOTICE, expiresSoon, EXTEND_LABEL, extendedMessage, formatTime, MOCK_BADGE, NO_COLLECTIONS,
  NO_PENDING, NO_PENDING_RESULTS, OPEN_FIRST, OPEN_LABEL, openStatus, SEARCH_PLACEHOLDER, SESSION_EXPIRED,
  SESSION_NOT_OPEN,
} from '@/constants/cash'
import { differenceTone } from '@/services/cash/cashMath'
import { TENDER_METHOD_LABELS, type CreateCollectionResponse } from '@/types/cash'
import { useNow } from '@/hooks/cash/useNow'
import { SessionDialog } from '@/components/cash/SessionDialog'
import styles from '@/components/cash/Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')


export function CashRoute() {
  return <CashGuard need="operate"><CashPage /></CashGuard>
}

/** `#caja` of the mockup (pages/caja.html): shift, pending invoices, collection with several payment methods, receipt and count. */
function CashPage() {
  const companyId = useActiveCompanyId() as number
  const { canReadReceivables } = useCashAccess()
  const { data: session, error: sessionError, isLoading, refetch } = useGetCurrentSessionQuery({ companyId })
  const open = session && session.status === 'OPEN' ? session : null
  const now = useNow()
  const expiresAt = open?.expiresAt ? Date.parse(open.expiresAt) : null
  const overdue = expiresAt !== null && now >= expiresAt && !open?.expired
  // The server says that it expired; the computer's clock, which may be wrong, only decides when to ask again.
  useEffect(() => { if (overdue) void refetch() }, [overdue, now, refetch])
  const expiring = open && !open.expired && expiresAt !== null ? open as ExpiringSession : null
  const soon = expiring && expiresAt !== null && expiresAt - now <= WARNING_MS ? expiring : null
  const blocked = !open ? OPEN_FIRST : open.expired ? COUNT_FIRST : null
  const [extending, setExtending] = useState(false)
  const [dialog, setDialog] = useState<'open' | CashSession | null>(null)
  const [closed, setClosed] = useState<CashSession | null>(null)
  const [editing, setEditing] = useState<string | null>(null)
  const [receipt, setReceipt] = useState<CreateCollectionResponse | null>(null)
  const [toast, showToast] = useToast()
  const list = useListQueryParams({})
  const pending = useGetReceivablesQuery(
    { companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined },
    { skip: !canReadReceivables },
  )

  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'invoice', header: t('invoice'), render: (receivable) => <InvoiceNumber row={receivable} /> },
    { key: 'customer', header: t('customer'), render: (receivable) => receivable.customerName },
    { key: 'total', header: t('total'), align: 'end', render: (receivable) => formatMoney(receivable.total) },
    { key: 'balance', header: t('balanceDue'), align: 'end', render: (receivable) => formatMoney(receivable.balance) },
  ]

  return (
    <>
      <PageHeader title={CASH_TITLE} description={CASH_DESCRIPTION} actions={
        <Button disabled={isLoading || Boolean(sessionError)} onClick={() => { setClosed(null); setDialog(open ?? 'open') }}>
          {open ? CLOSE_LABEL : OPEN_LABEL}
        </Button>
      } />
      <p className={styles.status} role="status">
        {isLoading ? t('checking') : open ? openStatus(open, now) : CLOSED_STATUS}
        {featureFlags.mockCash && <Badge tone="info">{MOCK_BADGE}</Badge>}
      </p>
      {sessionError && (
        <Alert variant="error"><p>{getErrorMessage(sessionError)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
      )}
      {open?.expired && (
        <Alert variant="error"><p>{EXPIRED_NOTICE}</p><Button variant="link" onClick={() => setDialog(open)}>{COUNT_LABEL}</Button></Alert>
      )}
      {soon && (
        <Alert variant="info"><p>{expiresSoon(soon.expiresAt, now)}</p><Button variant="link" onClick={() => setExtending(true)}>{EXTEND_LABEL}</Button></Alert>
      )}
      <Indicators items={[
        { label: t('shiftPayments'), value: formatMoney(open?.totals.collected ?? '0.00') },
        { label: t('pendingInvoices'), value: pending.data ? String(pending.data.totalElements) : undefined },
        { label: t('netCash'), value: formatMoney(open ? subtractMoney(open.totals.expectedCash, open.openingFloat) : '0.00') },
        { label: t('otherMethods'), value: formatMoney(open?.totals.otherMethods ?? '0.00') },
      ]} />
      <SessionDialog mode={dialog} onClose={() => setDialog(null)}
        onOpened={() => { setDialog(null); setReceipt(null); showToast(t('opened')) }}
        onAlreadyOpen={() => { setDialog(null); setReceipt(null); showToast(ALREADY_OPEN) }}
        onClosed={(result) => { setDialog(null); setEditing(null); setReceipt(null); setClosed(result) }} />
      <ExtendDialog session={extending ? expiring : null} onClose={() => setExtending(false)}
        onExtended={(result) => { setExtending(false); if (result.expiresAt) showToast(extendedMessage(result.expiresAt, Date.now())) }} />
      {closed && <ClosingResult session={closed} onDismiss={() => setClosed(null)} />}
      {canReadReceivables && (
        <ListPanel
          caption={t('pendingInvoices')}
          search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: t('searchLabel') }}
          filter={[]}
          columns={columns}
          rowKey={(receivable) => receivable.invoiceId}
          actionsHeader={t('action')}
          actions={(receivable) => (
            <Button variant="primary" disabled={blocked !== null} title={blocked ?? undefined} aria-describedby={blocked ? 'cash-blocked' : undefined}
              onClick={() => { setReceipt(null); setEditing(receivable.invoiceId) }}>{t('collect')}</Button>
          )}
          data={pending.data}
          loading={pending.isFetching}
          errorMessage={pending.error ? getErrorMessage(pending.error) : null}
          onRetry={() => void pending.refetch()}
          onPageChange={list.setPage}
          emptyText={NO_PENDING}
          noResultsText={NO_PENDING_RESULTS}
          filtered={list.hasFilters}
          showTotal
        />
      )}
      {blocked && <span id="cash-blocked" hidden>{blocked}</span>}
      <CollectionEditor invoiceId={editing} session={open} onCancel={() => setEditing(null)}
        onCollected={(result) => { setEditing(null); setReceipt(result); showToast(collectedMessage(result.collection.number)) }}
        onAlreadyPaid={() => { setEditing(null); showToast(ALREADY_PAID) }}
        onSessionClosed={() => { setEditing(null); setReceipt(null); showToast(SESSION_NOT_OPEN) }}
        onSessionExpired={() => { setEditing(null); setReceipt(null); showToast(SESSION_EXPIRED) }} />
      {receipt && <CollectionReceipt result={receipt} />}
      {open && <SessionHistory session={open} />}
      <Toast {...toast} />
    </>
  )
}

function InvoiceNumber({ row }: { row: ReceivableSummary }) {
  const { canReadReceivables } = useCashAccess()
  if (!canReadReceivables) return <>{row.invoiceNumber}</>
  return <Link to={`/receivables/${row.invoiceId}`}>{row.invoiceNumber}</Link>
}

function AmountPairs({ items }: { items: readonly [string, ReactNode][] }) {
  return <dl className={styles.receipt}>{items.map(([key, values]) => <div key={key} style={{ display: 'contents' }}><dt>{key}</dt><dd>{values}</dd></div>)}</dl>
}

/**
 * `#recibo-caja`: the register receipt is `RCJ-…`. Each payment method that applied an amount created an invoice
 * payment `REC-…` (`tenders[].paymentId`), which is shown as secondary data with its number from the receivable's
 * history.
 * The amounts are the server's.
 */
function CollectionReceipt({ result: { collection, invoice } }: { result: CreateCollectionResponse }) {
  // The receipt is given to the customer: on paper, the company's language.
  const t = usePrintTranslator('cash')
  const doc = usePrintTranslator('documents')
  const ref = useRef<HTMLDivElement>(null)
  const companyId = useActiveCompanyId() as number
  const { canReadReceivables } = useCashAccess()
  const { data: receivable } = useGetReceivableQuery({ companyId, invoiceId: collection.invoiceId }, { skip: !canReadReceivables })
  const numberOf = (paymentId: string) => receivable?.payments.find((payment) => payment.id === paymentId)?.number ?? null
  const tenders = (
    <ul className={styles.tenders} aria-label={t('receiptTendersLabel')}>
      {collection.tenders.map((tender, index) => (
        <li key={index}>
          {t('tenderLine', { method: doc(`method_${tender.method}`), amount: formatMoney(tender.amount) })}
          {tender.reference && <span className={styles.muted}>{t('tenderReference', { reference: tender.reference })}</span>}
          {tender.paymentId && <span className={styles.muted}>{t('tenderPayment', { number: numberOf(tender.paymentId) ?? '…' })}</span>}
        </li>
      ))}
    </ul>
  )
  return (
    <div ref={ref}><Panel as="article" className={styles.panel} aria-labelledby="cash-receipt-title">
      <h2 id="cash-receipt-title">{t('receiptTitle')}</h2>
      <AmountPairs items={[
        [t('receipt'), collection.number], [t('invoice'), collection.invoiceNumber], [t('customer'), collection.customerName],
        [t('receiptTenders'), tenders], [t('received'), formatMoney(collection.received)], [t('applied'), formatMoney(collection.applied)],
        [t('change'), formatMoney(collection.change)], [t('newBalance'), formatMoney(invoice.balance)],
      ]} />
      <Button variant="secondary" onClick={() => printSection(ref.current)}>{t('printReceipt')}</Button>
    </Panel></div>
  )
}

/** Result of the count (without `alert`): the closed shift with its difference. */
function ClosingResult({ session, onDismiss }: { session: CashSession; onDismiss: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  const difference = session.difference ?? '0.00'
  return (
    <div ref={ref}><Panel as="article" className={styles.panel} aria-labelledby="cash-closing-title">
      <h2 id="cash-closing-title">{CLOSING_TITLE}</h2>
      <AmountPairs items={[
        [t('shift'), session.number], [t('expected'), formatMoney(session.totals.expectedCash)], [t('counted'), formatMoney(session.countedCash ?? '0.00')],
        [t('difference'), <span className={styles[differenceTone(difference)]}>{formatMoney(difference)}</span>],
        ...(session.notes ? [[t('notes'), session.notes] as [string, ReactNode]] : []),
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={onDismiss}>{common('close')}</Button>
        <Button variant="secondary" onClick={() => printSection(ref.current)}>{t('printClosing')}</Button>
      </div>
    </Panel></div>
  )
}

/** "Historial del turno": the collections and cash sales of the open shift, from most recent to oldest. */
function SessionHistory({ session }: { session: CashSession }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, refetch } = useGetSessionQuery({ companyId, sessionId: session.id })
  return (
    <Panel as="article" className={styles.panel} aria-labelledby="cash-history-title">
      <div className={styles.section} style={{ marginTop: 0 }}>
        <h2 id="cash-history-title">{t('sessionHistory')}</h2>
        <LinkButton to="/cash/sessions">{t('viewSessions')}</LinkButton>
      </div>
      {data ? (<>
        {data.collections.length === 0 ? <p className={styles.muted}>{NO_COLLECTIONS}</p> : (
          <ul className={styles.history} aria-label={t('shiftPayments')}>
            {data.collections.map((collection) => (
              <li key={collection.id}>
                <strong>{collection.number}</strong>
                <span>{formatTime(collection.createdAt)}</span>
                <span>{collection.invoiceNumber}</span>
                <span>{collection.customerName}</span>
                <strong>{formatMoney(collection.applied)}</strong>
                <span className={styles.muted}>{collection.tenders.map((tender) => TENDER_METHOD_LABELS[tender.method]).join(', ')}</span>
              </li>
            ))}
          </ul>
        )}
        <CashDocuments session={data} />
      </>) : error ? (
        <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
      ) : <Spinner />}
    </Panel>
  )
}
