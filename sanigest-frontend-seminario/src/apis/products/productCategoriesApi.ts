import type { ProductBrand, ProductBrandInput, ProductCategory, ProductCategoryInput } from '@/types/products'
import { baseApi, companyPath } from '@/apis/client'
import { withoutEmptyValues } from '@/apis/client/fileRequest'

/** The company's categories and brands (catalog-service), the inactive ones included. */
export const productCategoriesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getProductCategories: build.query<ProductCategory[], number>({
      query: (companyId) => companyPath(companyId, '/product-categories'),
      providesTags: ['ProductCategory'],
    }),
    createProductCategory: build.mutation<ProductCategory, { companyId: number; body: ProductCategoryInput }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/product-categories'), method: 'POST', body: withoutEmptyValues(body) }),
      invalidatesTags: ['ProductCategory'],
    }),
    updateProductCategory: build.mutation<ProductCategory, {
      companyId: number; id: string; body: ProductCategoryInput & { active: boolean; version: number }
    }>({
      query: ({ companyId, id, body }) => ({ url: companyPath(companyId, `/product-categories/${id}`), method: 'PUT', body: withoutEmptyValues(body) }),
      invalidatesTags: ['ProductCategory'],
    }),
    getProductBrands: build.query<ProductBrand[], number>({
      query: (companyId) => companyPath(companyId, '/product-brands'),
      providesTags: ['ProductBrand'],
    }),
    createProductBrand: build.mutation<ProductBrand, { companyId: number; body: ProductBrandInput }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/product-brands'), method: 'POST', body }),
      invalidatesTags: ['ProductBrand'],
    }),
    updateProductBrand: build.mutation<ProductBrand, { companyId: number; id: string; body: ProductBrandInput & { active: boolean; version: number } }>({
      query: ({ companyId, id, body }) => ({ url: companyPath(companyId, `/product-brands/${id}`), method: 'PUT', body }),
      invalidatesTags: ['ProductBrand'],
    }),
  }),
})

export const {
  useCreateProductBrandMutation, useCreateProductCategoryMutation, useGetProductBrandsQuery, useGetProductCategoriesQuery,
  useUpdateProductBrandMutation, useUpdateProductCategoryMutation,
} = productCategoriesApi
