import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useGetPurchaseQuery, useLazyGetPurchaseQuery, useUpdatePurchaseMutation } from '@/apis/purchases/purchasesApi'
import { toPurchaseRequest } from '@/services/purchases/purchaseMappers'
import { PURCHASE_FORM_FIELDS, type PurchaseFormValues } from '@/schemas/purchases'
import type { PurchaseDetail } from '@/types/purchases'
import { PurchaseForm, type PurchaseSubmit } from '@/components/purchases/PurchaseForm'
import { PurchasesGuard } from '@/components/purchases/PurchasesGuard'
import { ALREADY_REGISTERED, PURCHASES_TITLE, UNCERTAIN } from '@/constants/purchases'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'

const t = translator('purchases')
const common = translator('common')

const NOT_FOUND = t('notFound')

export function EditPurchaseRoute() {
  const { purchaseId = '' } = useParams()
  return <PurchasesGuard need="update"><EditPurchasePage key={purchaseId} id={purchaseId} /></PurchasesGuard>
}

/** Drafts only: a registered document is immutable (the server answers 409). */
function EditPurchasePage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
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
        onSubmit={(submit, setError) => editor.submit(submit, setError)} onCancel={editor.cancel} notice={editor.notice && <RecordNotice notice={editor.notice} />}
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
