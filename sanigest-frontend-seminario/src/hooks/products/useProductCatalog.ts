import { useCallback, useMemo } from 'react'
import { useGetProductBrandsQuery, useGetProductCategoriesQuery } from '@/apis/products/productCategoriesApi'
import { categoryPath, type ProductCatalog } from '@/services/products/categories'
import type { ProductBrand, ProductCategory } from '@/types/products'

const NO_CATEGORIES: readonly ProductCategory[] = []
const NO_BRANDS: readonly ProductBrand[] = []

/** The company's categories and brands. The items only carry their ids: the names come from here. */
export function useProductCatalog(companyId: number) {
  const categoriesQuery = useGetProductCategoriesQuery(companyId)
  const brandsQuery = useGetProductBrandsQuery(companyId)
  const { data: categories = NO_CATEGORIES, refetch: refetchCategories } = categoriesQuery
  const { data: brands = NO_BRANDS, refetch: refetchBrands } = brandsQuery
  const catalog = useMemo<ProductCatalog>(() => ({ categories, brands }), [categories, brands])
  /** What the server has now. It throws `ApiError`. */
  const reload = useCallback(async (): Promise<ProductCatalog> => {
    const [nextCategories, nextBrands] = await Promise.all([refetchCategories().unwrap(), refetchBrands().unwrap()])
    return { categories: nextCategories, brands: nextBrands }
  }, [refetchCategories, refetchBrands])
  return {
    catalog, categories, brands, reload,
    isReady: categoriesQuery.data !== undefined && brandsQuery.data !== undefined,
    isLoading: categoriesQuery.isLoading || brandsQuery.isLoading,
    error: categoriesQuery.error ?? brandsQuery.error,
    refetch: () => { void refetchCategories(); void refetchBrands() },
    /** `null` while they load. */
    pathOf: (id: string) => {
      const category = categories.find((candidate) => candidate.id === id)
      return category ? categoryPath(category, categories) : null
    },
    brandNameOf: (id: string) => brands.find((brand) => brand.id === id)?.name ?? null,
  }
}
