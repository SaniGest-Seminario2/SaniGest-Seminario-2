import { zodResolver } from '@hookform/resolvers/zod'
import { faArrowDown, faArrowUp, faRightLeft } from '@fortawesome/free-solid-svg-icons'
import { useRef, useState, type ChangeEvent } from 'react'
import { useForm } from 'react-hook-form'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { featureFlags } from '@/shared/config/env'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { printSection } from '@/shared/lib/printSection'
import { Actions, Alert, Badge, Button, DetailList, Icon, LinkButton, Modal, Spinner, TextAreaField } from '@/components/ui'
import {
  useAttachSupportMutation, useDownloadSupportMutation, useGetMovementQuery, useVoidMovementMutation,
} from '@/apis/movements/movementsApi'
import { useMovementsAccess } from '@/hooks/access/movementsAccess'
import { fileSize, methodLabel, signedAmount } from '@/services/movements/format'
import { supportProblem, VOID_REASON_MAX, voidSchema } from '@/schemas/movements'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { categoryLabel, conceptLabel, taxTypeLabel } from '@/services/movements/labels'
import { SUPPORT_TYPES, type MovementDetail, type MovementOrigin, type MovementType } from '@/types/movements'
import styles from './Movements.module.css'
import { OPEN_ORIGIN, MOCK_ORIGIN_HINT, ATTACH, REPLACE, FILE_LABEL, NO_SUPPORT, VOID_LABEL, VOID_NOTE, ALREADY_VOIDED, VOID_UNCERTAIN } from '@/constants/movements'

const t = translator('movements')
const common = translator('common')
const doc = translator('documents')
/** What is seen and also printed: on paper, in the company's language. */
function usePrintedTexts() {
  return { t: usePrintTranslator('movements'), doc: usePrintTranslator('documents') }
}
type PrintedTexts = ReturnType<typeof usePrintedTexts>

/** `#detalle-movimiento` of the mockup. It is not edited; a manual movement can be voided and has its supporting document. */
export function MovementDetailModal({ id, onClose }: { /** `null` = closed. */ id: string | null; onClose: () => void }) {
  const [busy, setBusy] = useState(false)
  const { t } = usePrintedTexts()
  return (
    <Modal open={id !== null} title={t('detailTitle')} onClose={onClose} busy={busy} className={styles.detailModal}>
      {id !== null && <DetailBody id={id} onBusy={setBusy} />}
    </Modal>
  )
}

type OnBusy = (busy: boolean) => void

function DetailBody({ id, onBusy }: { id: string; onBusy: OnBusy }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, isFetching, refetch } = useGetMovementQuery({ companyId, id })
  const { canCreate: canManage } = useMovementsAccess()
  const [voiding, setVoiding] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const ref = useRef<HTMLDivElement>(null)
  const texts = usePrintedTexts()
  if (data && voiding) {
    return <VoidForm movement={data} companyId={companyId} onBusy={onBusy} onDone={(result) => { setNotice(result); setVoiding(false) }} />
  }
  if (data) {
    const manual = data.origin === 'MANUAL'
    return (
      <div ref={ref} className={styles.details}>
        <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
        {data.voided && (
          <Alert title={texts.t('voidedTitle')}>
            <p>{data.voidReason}</p>
            <p>{[data.voidedBy, data.voidedAt && formatDateTime(data.voidedAt)].filter(Boolean).join(' · ')}</p>
          </Alert>
        )}
        <MovementSummary movement={data} texts={texts} />
        <DetailList items={detailItems(data, texts)} />
        {manual && <MovementSupport movement={data} companyId={companyId} canAttach={canManage && !data.voided} onBusy={onBusy} />}
        <div className={`${styles.detailActions} ${styles.printHidden}`}>
          <Actions>
            <OriginLink movement={data} />
            {/* The whole dialog is printed, with its title. */}
            <Button variant="secondary" onClick={() => printSection(ref.current?.closest('dialog'))}>{common('print')}</Button>
            {manual && canManage && !data.voided && (
              <Button variant="danger" disabled={isFetching} onClick={() => { setNotice(null); setVoiding(true) }}>{VOID_LABEL}</Button>
            )}
          </Actions>
        </div>
      </div>
    )
  }
  if (error && !isFetching) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  return <Spinner />
}

type ActionProps = { movement: MovementDetail; companyId: number; onBusy: OnBusy }

/** Attached document: download it and, if allowed, upload or replace it. */
function MovementSupport({ movement: { id, support }, companyId, canAttach, onBusy }: ActionProps & { canAttach: boolean }) {
  const [attach, { isLoading: attaching }] = useAttachSupportMutation()
  const [download, { isLoading: downloading }] = useDownloadSupportMutation()
  const [problem, setProblem] = useState<string | null>(null)
  const input = useRef<HTMLInputElement>(null)

  async function onFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0]
    // Empty, so that choosing the same file again gives notice again.
    event.target.value = ''
    if (!file) return
    const invalid = supportProblem(file)
    setProblem(invalid)
    if (invalid) return
    onBusy(true)
    try {
      const { error } = await attach({ companyId, id, file })
      if (error) setProblem(attachError(error))
    } finally {
      onBusy(false)
    }
  }
  async function onDownload(fileName: string) {
    const { error } = await download({ companyId, id, fileName })
    setProblem(error ? getErrorMessage(error) : null)
  }

  return (
    <div className={`${styles.support} ${styles.printHidden}`}>
      <p>
        <strong>{t('support')} </strong>
        {support ? support.fileName : NO_SUPPORT}
        {support && <small>{[fileSize(support.size), support.uploadedBy, formatDateTime(support.uploadedAt)].join(' · ')}</small>}
      </p>
      {problem && <Alert variant="error">{problem}</Alert>}
      <Actions>
        {support && (
          <Button variant="secondary" loading={downloading} loadingText={t('downloading')} disabled={attaching}
            onClick={() => void onDownload(support.fileName)}>{t('download')}</Button>
        )}
        {canAttach && (
          <>
            <input ref={input} type="file" hidden accept={SUPPORT_TYPES.join(',')} aria-label={FILE_LABEL}
              onChange={(event) => void onFile(event)} />
            <Button variant="secondary" loading={attaching} loadingText={t('uploading')}
              onClick={() => input.current?.click()}>{support ? REPLACE : ATTACH}</Button>
          </>
        )}
      </Actions>
    </div>
  )
}

/** A 400 carries the reason per field (`content: …`): here the reason is enough. */
function attachError(error: unknown): string {
  const [reason] = isApiError(error) && error.status === 400 ? Object.values(error.fieldErrors) : []
  return reason ?? getErrorMessage(error, { 409: ALREADY_VOIDED, 413: t('supportSize') })
}

/** `onDone` returns to the detail, with a notice if it is necessary to check how it ended up. */
function VoidForm({ movement, companyId, onBusy, onDone }: ActionProps & { onDone: (notice: string | null) => void }) {
  const { register, handleSubmit, setError, formState: { errors } } = useForm<{ reason: string }>({
    resolver: zodResolver(voidSchema), defaultValues: { reason: '' },
  })
  const [voidMovement] = useVoidMovementMutation()
  const [notice, setNotice] = useState<string | null>(null)

  async function send({ reason }: { reason: string }) {
    onBusy(true)
    try {
      const { error } = await voidMovement({ companyId, id: movement.id, reason })
      if (!error) onDone(null)
      else if (isUncertainWrite(error)) onDone(VOID_UNCERTAIN)
      else if (isApiError(error) && error.status === 409) onDone(ALREADY_VOIDED)
      else setNotice(applyServerErrors(error, setError, ['reason']))
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(values))

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate>
      <p className={styles.note}><strong>{movement.number}</strong> · {conceptLabel(movement)} · {formatMoney(movement.amount)}. {VOID_NOTE}</p>
      <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
      <div className={styles.summary}>
        <TextAreaField label={doc('reason')} required rows={3} maxLength={VOID_REASON_MAX} error={errors.reason?.message} {...register('reason')} />
      </div>
      <Actions>
        <Button variant="secondary" onClick={() => onDone(null)} disabled={saving}>{common('back')}</Button>
        <Button type="submit" variant="danger" loading={saving} loadingText={t('voiding')}>{t('voidSubmit')}</Button>
      </Actions>
    </form>
  )
}

const TYPE_LOOK = {
  INCOME: { icon: faArrowDown, tone: 'success', className: styles.isIncome },
  EXPENSE: { icon: faArrowUp, tone: 'danger', className: styles.isExpense },
  INTERNAL_TRANSFER: { icon: faRightLeft, tone: 'info', className: styles.isTransfer },
} as const satisfies Record<MovementType, unknown>

/** The main data of the movement: how much, what it was, when and its number. */
function MovementSummary({ movement, texts: { t } }: { movement: MovementDetail; texts: PrintedTexts }) {
  const look = TYPE_LOOK[movement.type]
  return (
    <div className={`${styles.hero} ${look.className}`}>
      <span className={styles.heroIcon}><Icon icon={look.icon} /></span>
      <div className={styles.heroText}>
        <p className={movement.voided ? `${styles.heroAmount} ${styles.voided}` : styles.heroAmount}>{signedAmount(movement)}</p>
        <p className={styles.heroConcept}>{conceptLabel(movement, t)}</p>
        <p className={styles.heroMeta}>{movement.number} · {formatBusinessDate(movement.date)}</p>
      </div>
      <div className={styles.heroBadges}>
        <Badge tone={look.tone}>{t(`type_${movement.type}`)}</Badge>
        {movement.voided && <Badge tone="neutral">{t('voided')}</Badge>}
      </div>
    </div>
  )
}

/** The rest of the data. An internal transfer has a destination account and no category; the others, the opposite. */
function detailItems(movementDetail: MovementDetail, { t, doc }: PrintedTexts) {
  const transfer = movementDetail.type === 'INTERNAL_TRANSFER'
  return [
    ...(transfer ? [] : [{ label: t('category'), value: movementDetail.category && categoryLabel(movementDetail.category, t) }]),
    ...(movementDetail.taxType ? [{ label: t('taxType'), value: taxTypeLabel(movementDetail.taxType, t) }] : []),
    { label: doc('origin'), value: t(`origin_${movementDetail.origin}`) },
    { label: t('method'), value: methodLabel(movementDetail, t) },
    // What was recorded before the account was requested does not have it.
    { label: t('account'), value: movementDetail.account ? accountLabel(movementDetail.account, t) : t('noAccount') },
    ...(transfer ? [{ label: t('target'), value: movementDetail.destinationAccount && accountLabel(movementDetail.destinationAccount, t) }] : []),
    { label: t('entity'), value: movementDetail.party },
    { label: t('voucher'), value: movementDetail.reference },
    { label: doc('remarks'), value: movementDetail.notes },
    { label: doc('recordedBy'), value: [movementDetail.createdBy, formatDateTime(movementDetail.createdAt)].filter(Boolean).join(' · ') },
  ].map(({ label, value }) => ({ label, value: value || '—' }))
}

const ORIGIN_PATHS: Readonly<Record<Exclude<MovementOrigin, 'MANUAL'>, string>> = {
  COLLECTION: '/receivables', CASH_SALE: '/invoices', SUPPLIER_PAYMENT: '/payables', CASH_PURCHASE: '/purchases',
  CREDIT_NOTE_REFUND: '/invoices', SUPPLIER_NOTE: '/purchases',
}

/** The movement's receivable or payable, or its cash invoice or purchase. Hidden in manual ones and without access to that module. */
function OriginLink({ movement: { origin, sourceId } }: { movement: MovementDetail }) {
  const { canOpenOrigin } = useMovementsAccess()
  if (sourceId === null || origin === 'MANUAL' || !canOpenOrigin(origin)) return null
  // The mock's collections and payments do not exist in their modules: the link would lead to a 404.
  if (featureFlags.mockMovements) return <Button variant="secondary" disabled title={MOCK_ORIGIN_HINT}>{OPEN_ORIGIN}</Button>
  return <LinkButton to={`${ORIGIN_PATHS[origin]}/${sourceId}`}>{OPEN_ORIGIN}</LinkButton>
}
