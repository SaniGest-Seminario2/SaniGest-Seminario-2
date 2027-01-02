import { useMemo } from 'react'
import { useParams } from 'react-router'
import { useGetPriceListQuery, useImportPriceListItemsMutation } from '@/apis/products/priceListsApi'
import { RecordStatus } from '@/components/common/RecordStatus'
import { ImportPage } from '@/components/data-import/ImportPage'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { PageHeader } from '@/components/ui'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { priceListImport } from '@/services/products/priceListImport'
import { translator } from '@/shared/i18n'

const t = translator('products')

const NOUN = { singular: t('priceNoun'), plural: t('pricesNoun') }

export function ImportPriceListRoute() {
  const { priceListId = '' } = useParams()
  return <ProductsGuard need="update"><ImportPriceListPage key={priceListId} id={priceListId} /></ProductsGuard>
}

function ImportPriceListPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const list = useGetPriceListQuery({ companyId, id })
  const { catalog, isReady, error, refetch } = useProductCatalog(companyId)
  const spec = useMemo(() => priceListImport(catalog), [catalog])
  const [send] = useImportPriceListItemsMutation()
  // Without the company's categories, every one in the file would look missing.
  if (!list.data || !isReady) {
    return (
      <>
        <PageHeader nested title={t('importPrices')} />
        <RecordStatus error={list.error ?? error} listPath="/products/price-lists" notFoundText={t('priceListNotFound')}
          onRetry={() => { void list.refetch(); refetch() }} />
      </>
    )
  }
  return (
    <ImportPage title={t('importPricesOf', { name: list.data.name })} noun={NOUN} listPath={`/products/price-lists/${encodeURIComponent(id)}`} spec={spec}
      preview={['sku', 'category', 'subcategory', 'fixedPrice', 'percent', 'minQuantity']} note={t('importPricesNote')}
      send={(rows, validateOnly) => send({ companyId, id, rows, validateOnly }).unwrap()} />
  )
}
