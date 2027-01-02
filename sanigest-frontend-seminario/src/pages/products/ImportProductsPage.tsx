import { useMemo } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ImportPage } from '@/components/data-import/ImportPage'
import { translator } from '@/shared/i18n'
import { MissingClassificationNotice } from '@/components/products/MissingClassificationNotice'
import { RecordStatus } from '@/components/common/RecordStatus'
import { PageHeader } from '@/components/ui'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { getErrorMessage } from '@/errors/apiError'
import { missingClassification } from '@/services/products/importClassification'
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
  const { canRead, canUpdate } = useProductsAccess()
  const quantityDecimals = useQuantityDecimals(companyId)
  const { catalog, isReady, error, refetch, reload } = useProductCatalog(companyId)
  const spec = useMemo(() => productImport(quantityDecimals, catalog), [quantityDecimals, catalog])
  const [send] = useImportProductsMutation()
  // Without the company's categories, every one in the file would look missing.
  if (!isReady) {
    return (
      <>
        <PageHeader nested title={t('importTitle')} />
        <RecordStatus error={error} listPath={canRead ? '/products' : '/'} onRetry={refetch} notFoundText={t('listUnavailable')} />
      </>
    )
  }
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath={canRead ? '/products' : undefined} spec={spec}
      preview={['name', 'sku', 'type', 'category', 'subcategory', 'brand', 'price', 'taxRate', 'initialStock']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()}
      fix={(rows, recheck) => (
        <MissingClassificationNotice companyId={companyId} missing={missingClassification(rows, catalog)} canCreate={canUpdate}
          onFinished={async (problem) => {
            try {
              await recheck(productImport(quantityDecimals, await reload()), problem)
            } catch (reloadError) {
              await recheck(spec, problem ?? getErrorMessage(reloadError))
            }
          }} />
      )} />
  )
}
