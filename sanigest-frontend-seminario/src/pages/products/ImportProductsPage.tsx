import { useMemo } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ImportPage } from '@/components/data-import/ImportPage'
import { translator } from '@/shared/i18n'
import { useImportProductsMutation } from '@/apis/products/productsApi'
import { productImport } from '@/services/products/productImport'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { ProductsGuard } from '@/components/products/ProductsGuard'

const t = translator('products')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportProductsRoute() {
  return <ProductsGuard need="create"><ImportProductsPage /></ProductsGuard>
}

function ImportProductsPage() {
  const companyId = useActiveCompanyId() as number
  const { canRead } = useProductsAccess()
  const quantityDecimals = useQuantityDecimals(companyId)
  const spec = useMemo(() => productImport(quantityDecimals), [quantityDecimals])
  const [send] = useImportProductsMutation()
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath={canRead ? '/products' : undefined} spec={spec}
      preview={['name', 'sku', 'type', 'price', 'taxRate', 'initialStock']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
