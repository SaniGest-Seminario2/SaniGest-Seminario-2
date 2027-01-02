import { Link } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { StrongText } from '@/components/common/StrongText'
import { ImportPage } from '@/components/data-import/ImportPage'
import { NoAccessPage } from '@/components/common/StatusPages'
import { translator } from '@/shared/i18n'
import { useImportOpeningPayablesMutation } from '@/apis/payables/payablesApi'
import { payableImport } from '@/services/payables/payableImport'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { PayablesGuard } from '@/components/payables/PayablesGuard'

const t = translator('payables')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportPayablesRoute() {
  return <PayablesGuard><ImportPayablesPage /></PayablesGuard>
}

function ImportPayablesPage() {
  const companyId = useActiveCompanyId() as number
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
