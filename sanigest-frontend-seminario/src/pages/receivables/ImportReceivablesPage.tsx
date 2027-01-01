import { Link } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { StrongText } from '@/components/common/StrongText'
import { ImportPage } from '@/components/data-import/ImportPage'
import { NoAccessPage } from '@/components/common/StatusPages'
import { translator } from '@/shared/i18n'
import { useImportOpeningReceivablesMutation } from '@/apis/receivables/receivablesApi'
import { receivableImport } from '@/services/receivables/receivableImport'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { ReceivablesGuard } from '@/components/receivables/ReceivablesGuard'

const t = translator('receivables')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportReceivablesRoute() {
  return <ReceivablesGuard><ImportReceivablesPage /></ReceivablesGuard>
}

function ImportReceivablesPage() {
  const companyId = useActiveCompanyId() as number
  const { canImport } = useReceivablesAccess()
  const [send] = useImportOpeningReceivablesMutation()
  if (!canImport) return <NoAccessPage />
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath="/receivables" spec={receivableImport}
      preview={['customerTaxId', 'customerName', 'number', 'issueDate', 'dueDate', 'balance']}
      note={<StrongText as={(text) => <Link to="/customers">{text}</Link>}>{t('importNote')}</StrongText>}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
