import { useParams } from 'react-router'
import { useGetPriceListQuery } from '@/apis/products/priceListsApi'
import { RecordStatus } from '@/components/common/RecordStatus'
import { PriceListForm } from '@/components/products/PriceListForm'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { PageHeader } from '@/components/ui'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { translator } from '@/shared/i18n'

const t = translator('products')

export function PriceListRoute() {
  const { priceListId = '' } = useParams()
  return <ProductsGuard need="read"><PriceListPage key={priceListId} id={priceListId} /></ProductsGuard>
}

export function NewPriceListRoute() {
  return <ProductsGuard need="update"><NewPriceListPage /></ProductsGuard>
}

function NewPriceListPage() {
  const companyId = useActiveCompanyId() as number
  return (
    <>
      <PageHeader nested title={t('priceLists')} />
      <PriceListForm companyId={companyId} />
    </>
  )
}

function PriceListPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, isFetching, refetch } = useGetPriceListQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={t('priceLists')} />
      {data && !isFetching && !error
        ? <PriceListForm key={data.version} companyId={companyId} list={data} />
        : <RecordStatus error={isFetching ? undefined : error} listPath="/products/price-lists" onRetry={() => void refetch()} notFoundText={t('priceListNotFound')} />}
    </>
  )
}
