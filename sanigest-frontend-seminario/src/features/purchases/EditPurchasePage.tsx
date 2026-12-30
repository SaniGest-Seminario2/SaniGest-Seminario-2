import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetPurchaseQuery, useLazyGetPurchaseQuery, useUpdatePurchaseMutation } from './api/purchasesApi'
import { toPurchaseRequest } from './model/mappers'
import { PURCHASE_FORM_FIELDS, type PurchaseFormValues } from './model/schemas'
import type { PurchaseDetail } from './model/types'
import { PurchaseForm, type PurchaseSubmit } from './PurchaseForm'
import { PurchasesGuard } from './PurchasesGuard'
import { ALREADY_REGISTERED, PURCHASES_TITLE, UNCERTAIN } from './model/texts'
import { usePurchasesAccess } from './model/purchasesAccess'

const t = translator('purchases')
const common = translator('common')

const NOT_FOUND = t('notFound')

export function EditPurchaseRoute() {
  const { purchaseId = '' } = useParams()
  return <PurchasesGuard need="update"><EditPurchasePage key={purchaseId} id={purchaseId} /></PurchasesGuard>
}

/** Drafts only: a registered document is immutable (the server answers 409). */
function EditPurchasePage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/purchases')
  const detailPath = `/purchases/${id}`
  const query = useGetPurchaseQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchPurchase] = useLazyGetPurchaseQuery()
  const [updatePurchase] = useUpdatePurchaseMutation()
  const { updatableTypes } = usePurchasesAccess()
  const registered = (
    <Alert variant="error">
      <p>{ALREADY_REGISTERED}</p>
      <LinkButton to={detailPath} state={{ from: listPath }}>{common('viewDetail')}</LinkButton>
    </Alert>
  )
  const editor = useRecordEditor<PurchaseDetail, PurchaseFormValues, PurchaseSubmit>({
    query,
    fields: PURCHASE_FORM_FIELDS,
    save: ({ values, status }, version) =>
      updatePurchase({ companyId, id, body: { ...toPurchaseRequest(values, status), version } }).unwrap(),
    reload: () => fetchPurchase({ companyId, id }).unwrap(),
    // Another user registered it while it was being edited.
    explainConflict: (current) => (current.status === 'REGISTERED' ? registered : null),
    uncertainNotice: (
      <Alert variant="error">
        <p>{UNCERTAIN}</p>
        <LinkButton to={listPath}>{common('checkList')}</LinkButton>
      </Alert>
    ),
    detailPath,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record?.status === 'REGISTERED') {
    content = <Panel as="article">{registered}</Panel>
  } else if (editor.record) {
    // The `key` remounts the form when another version is loaded.
    content = (
      <PurchaseForm key={editor.record.version} companyId={companyId} draft={editor.record}
        onSubmit={(submit, setError) => editor.submit(submit, setError)} onCancel={editor.cancel} notice={editor.notice}
        allowedTypes={updatableTypes} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader nested title={PURCHASES_TITLE} />
      {content}
    </>
  )
}
