import { Link } from 'react-router'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { StrongText } from '@/shared/components/StrongText'
import { ImportPage } from '@/features/data-import/ImportPage'
import { NoAccessPage } from '@/shared/components/StatusPages'
import { translator } from '@/shared/i18n'
import { useImportOpeningReceivablesMutation } from './api/receivablesApi'
import { receivableImport } from './model/importSpec'
import { useReceivablesAccess } from '@/features/access/receivablesAccess'
import { ReceivablesGuard } from './ReceivablesGuard'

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
