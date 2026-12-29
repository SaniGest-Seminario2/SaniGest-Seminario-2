import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { StrongText } from '@/shared/components/StrongText'
import { ImportPage } from '@/features/data-import/ImportPage'
import { NoAccessPage } from '@/pages/pages'
import { translator } from '@/shared/i18n'
import { useImportOpeningPayablesMutation } from './api/payablesApi'
import { payableImport } from './model/importSpec'
import { usePayablesAccess } from './model/payablesAccess'
import { PayablesGuard } from './PayablesGuard'

const t = translator('payables')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportPayablesRoute() {
  return <PayablesGuard><ImportPayablesPage /></PayablesGuard>
}

function ImportPayablesPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canPay } = usePayablesAccess()
  const [send] = useImportOpeningPayablesMutation()
  if (!canPay) return <NoAccessPage />
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath="/payables" spec={payableImport}
      preview={['supplierTaxId', 'supplierName', 'type', 'number', 'documentDate', 'dueDate', 'balance']}
      note={<StrongText as={(text) => <Link to="/suppliers">{text}</Link>}>{t('importNote')}</StrongText>}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
