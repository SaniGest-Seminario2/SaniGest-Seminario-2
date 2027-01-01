import { Link } from 'react-router'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { Alert } from '@/components/ui'

const t = translator('transfers')

/** Between a single warehouse there is nothing to move. */
export function SingleWarehouseNotice() {
  const { canAdjustStock } = useProductsAccess()
  return (
    <Alert variant="info">
      <p>{t('needsTwo')} {canAdjustStock && <Link to="/inventory/warehouses">{t('goToWarehouses')}</Link>}</p>
    </Alert>
  )
}
