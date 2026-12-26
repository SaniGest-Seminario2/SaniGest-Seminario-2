import { useMemo } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { useImportProductsMutation } from './api/productsApi'
import { productImport } from './model/importSpec'
import { useProductsAccess } from './model/productsAccess'
import { useQuantityDecimals } from './model/useQuantityDecimals'
import { ProductsGuard } from './ProductsGuard'

const NOUN = { singular: 'artículo', plural: 'artículos' }

export function ImportProductsRoute() {
  return <ProductsGuard need="create"><ImportProductsPage /></ProductsGuard>
}

function ImportProductsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canRead } = useProductsAccess()
  const quantityDecimals = useQuantityDecimals(companyId)
  const spec = useMemo(() => productImport(quantityDecimals), [quantityDecimals])
  const [send] = useImportProductsMutation()
  return (
    <ImportPage title="Importar productos y servicios" noun={NOUN} listPath={canRead ? '/products' : undefined} spec={spec}
      preview={['name', 'sku', 'type', 'price', 'taxRate', 'initialStock']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
