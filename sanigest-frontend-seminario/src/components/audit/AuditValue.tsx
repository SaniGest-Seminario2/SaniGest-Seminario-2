import { skipToken } from '@reduxjs/toolkit/query'
import { useGetSupplierQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { valueText, type AuditNames } from '@/services/audit/changeTexts'
import { translator } from '@/shared/i18n'

const common = translator('common')

type AuditValueProps = { companyId: number; documentType: string | null; field: string; value: string | null; names: AuditNames }

/** A value before or after a change, as it is read on the other screens. */
export function AuditValue({ companyId, documentType, field, value, names }: AuditValueProps) {
  if (value === null) return '—'
  if (field === 'mainSupplierId') return <SupplierName companyId={companyId} id={value} />
  return valueText(field, value, documentType, names)
}

/** The log only stores which supplier it is. */
function SupplierName({ companyId, id }: { companyId: number; id: string }) {
  const { canRead } = useSuppliersAccess()
  const { data, isLoading } = useGetSupplierQuery(canRead ? { companyId, id } : skipToken)
  return data?.name ?? common(isLoading ? 'loading' : 'notAvailable')
}
