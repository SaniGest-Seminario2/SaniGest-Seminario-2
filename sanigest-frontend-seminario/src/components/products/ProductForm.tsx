import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, type ReactNode } from 'react'
import { Controller, useForm, useWatch, type UseFormSetError } from 'react-hook-form'
import { FormNotice } from '@/components/common/FormNotice'
import { Indicators } from '@/components/common/Indicators'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Button, CheckboxField, FormField, formStyles as form, MoneyInput, Panel, SelectField, TextAreaField, TextField } from '@/components/ui'
import { toProductFormValues } from '@/services/products/productMappers'
import { calculatePricing, formatMargin, isBelowCost } from '@/services/products/pricing'
import {
  DESCRIPTION_MAX, INVENTORY_DEFAULTS, PRODUCT_FORM_DEFAULTS, productSchema, type ProductFormInput, type ProductFormOutput,
} from '@/schemas/products'
import {
  PRODUCT_STATUS_LABELS, PRODUCT_STATUSES, PRODUCT_TYPE_LABELS, PRODUCT_TYPES,
  PRODUCT_UNIT_LABELS, TAX_OPTION_LABELS, TAX_OPTIONS, taxRateOf, TRACKING_LABELS, TRACKINGS, unitsOf, type ProductDetail, type ProductType,
} from '@/types/products'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { acceptsType, brandOptions, categoryOptions } from '@/services/products/categories'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { SupplierPicker } from '@/components/suppliers/SupplierPicker'
import { ProductUnitsFields } from './ProductUnitsFields'
import styles from './ProductForm.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

const TRACKING_HINTS = { NONE: t('trackingHint_NONE'), LOT: t('trackingHint_LOT'), SERIAL: t('trackingHint_SERIAL') } as const

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

type ProductFormProps = {
  companyId: number
  /** Item being edited; without it, it is a creation. */
  product?: ProductDetail
  /** Saves and resolves its errors: the field ones with `setError` and the general ones in `notice`. */
  onSubmit: (values: ProductFormOutput, setError: UseFormSetError<ProductFormInput>) => Promise<void>
  /** Leaves the form; if there are changes, `UnsavedChangesDialog` intercepts the navigation and asks for confirmation. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-articulo` of the mockup: the same fields and rules for creation and edit. */
export function ProductForm({ companyId, product, onSubmit, onCancel, notice }: ProductFormProps) {
  const quantityDecimals = useQuantityDecimals(companyId)
  const resolver = useMemo(() => zodResolver(productSchema(quantityDecimals)), [quantityDecimals])
  const {
    control, register, handleSubmit, setError, setValue, getValues, clearErrors,
    formState: { errors, isDirty },
  } = useForm<ProductFormInput, unknown, ProductFormOutput>({
    resolver, defaultValues: product ? toProductFormValues(product) : PRODUCT_FORM_DEFAULTS,
  })
  const [submit, saving] = useSingleSubmit((values: ProductFormOutput) => onSubmit(values, setError))

  const { categories, brands, error: catalogError } = useProductCatalog(companyId)
  const [type, unit, trackInventory, tracking] = useWatch({ control, name: ['type', 'unit', 'trackInventory', 'tracking'] })
  const [cost, price, taxRate] = useWatch({ control, name: ['cost', 'price', 'taxRate'] })
  const pricing = calculatePricing({ cost, price, taxRate: taxRateOf(taxRate) })
  const isProduct = type === 'PRODUCT'
  /** What its variants have and it does not: barcode, stock and availability. */
  const isParent = product?.hasVariants === true
  const currentStock = formatQuantity(product?.currentStock ?? '0')
  const hasStock = currentStock !== '0'

  /** Only on creation: each type has its categories and units, and a service has no barcode or inventory. */
  function changeType(next: ProductType) {
    const current = categories.find(({ id }) => id === getValues('categoryId'))
    const changes: Partial<ProductFormInput> = {
      ...INVENTORY_DEFAULTS,
      trackInventory: next === 'PRODUCT',
      barcode: '',
      unit: unitsOf(next)[0],
      units: [],
      // "Otros" works for both types.
      categoryId: current && acceptsType(current.kind, next) ? current.id : '',
    }
    for (const [field, value] of Object.entries(changes)) {
      setValue(field as keyof ProductFormInput, value, { shouldDirty: true })
    }
    clearErrors(Object.keys(changes) as (keyof ProductFormInput)[])
  }

  return (
    <Panel className={form.panel}>
      <FormNotice>{notice}</FormNotice>
      <form className={form.sections} onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>{product ? t('editItem') : t('newItem')}</h2>

        <h3>{doc('generalInfo')}</h3>
        <div className={form.grid}>
          {/* In the edit it is not registered: react-hook-form discards the value of a disabled control. */}
          <SelectField label={t('itemType')} required options={options(PRODUCT_TYPES, PRODUCT_TYPE_LABELS)} error={errors.type?.message}
            {...(product ? { value: type, disabled: true }
              : register('type', { onChange: (event: { target: { value: ProductType } }) => changeType(event.target.value) }))} />
          <TextField label={t('name')} placeholder={t('nameExample')} required autoComplete="off" {...register('name')} error={errors.name?.message} />
          <TextField label="SKU" placeholder={t('skuExample')} autoComplete="off" hint={t('skuHint')} {...register('sku')}
            error={errors.sku?.message} />
          {/* Controlled: the options arrive later and change with the type, and the browser would choose another one on its own. */}
          <Controller control={control} name="categoryId" render={({ field }) => (
            <SelectField label={common('category')} required {...field} error={errors.categoryId?.message ?? (catalogError ? t('classificationUnavailable') : undefined)}
              options={[{ value: '', label: common('selectCategory') }, ...categoryOptions(categories, type, product?.categoryId ?? '')]} />
          )} />
          <Controller control={control} name="brandId" render={({ field }) => (
            <SelectField label={t('brand')} {...field} error={errors.brandId?.message}
              options={[{ value: '', label: t('noBrand') }, ...brandOptions(brands, product?.brandId ?? '')]} />
          )} />
          {isProduct && !isParent && (
            <TextField label={t('barcode')} placeholder={t('barcodeExample')} autoComplete="off" {...register('barcode')} error={errors.barcode?.message} />
          )}
          <SelectField label={t('unitOfMeasure')} required options={options(unitsOf(type), PRODUCT_UNIT_LABELS)} {...register('unit')} value={unit}
            error={errors.unit?.message} />
          <div className={form.wide}>
          <TextAreaField label={common('description')} placeholder={t('descriptionPlaceholder')} rows={3} maxLength={DESCRIPTION_MAX} {...register('description')}
            error={errors.description?.message} />
          </div>
        </div>

        <h3>{t('financialInfo')}</h3>
        <div className={form.grid}>
          <Controller control={control} name="cost" render={({ field }) => (
            <MoneyInput label={t('costField')} required showPrefix={false} {...field} error={errors.cost?.message} />
          )} />
          <Controller control={control} name="price" render={({ field }) => (
            <MoneyInput label={t('priceField')} required showPrefix={false} allowEmpty {...field}
              error={errors.price?.message} />
          )} />
          <SelectField label="ITBIS" required options={options(TAX_OPTIONS, TAX_OPTION_LABELS)} {...register('taxRate')} error={errors.taxRate?.message} />
          <FormField label={t('finalPrice')}>
            {({ id }) => <output id={id} className={styles.finalPrice}>{formatMoney(pricing.finalPrice)}</output>}
          </FormField>
        </div>
        <Indicators pair items={[
          { label: t('unitGrossProfit'), value: formatMoney(pricing.grossProfit) },
          { label: t('estimatedMargin'), value: formatMargin(pricing.grossMargin) },
        ]} />
        <p className={styles.warning} role="status">
          {price !== '' && isBelowCost(price, cost) && t('belowCost')}
        </p>

        {isProduct && !isParent && (
          <>
            <h3>{t('otherUnits')}</h3>
            <ProductUnitsFields control={control} register={register} errors={errors.units} />
            <h3>{t('stockControl')}</h3>
            <div className={styles.check}>
              {product && product.trackInventory && hasStock
                ? <CheckboxField label={t('trackStock')} checked disabled readOnly error={errors.trackInventory?.message}
                    hint={t('trackStockLocked')} />
                : <CheckboxField label={t('trackStock')} {...register('trackInventory')} error={errors.trackInventory?.message} />}
            </div>
            {trackInventory && (
              <div className={form.grid}>
                <Controller control={control} name="tracking" render={({ field }) => (
                  <SelectField label={t('tracking')} options={options(TRACKINGS, TRACKING_LABELS)} {...field} disabled={hasStock}
                    error={errors.tracking?.message} hint={hasStock ? t('trackingLocked') : TRACKING_HINTS[field.value]} />
                )} />
                {tracking === 'SERIAL' && (
                  <TextField label={t('warrantyMonths')} placeholder={t('stockExample', { quantity: 12 })} inputMode="numeric" autoComplete="off" hint={t('warrantyHint')}
                    {...register('warrantyMonths')} error={errors.warrantyMonths?.message} />
                )}
                {product
                  ? <TextField label={t('stockOnHand')} value={currentStock} readOnly
                      hint={t('stockOnHandHint')} />
                  : tracking !== 'NONE' ? <TextField label={t('openingStock')} value="0" readOnly hint={t(tracking === 'LOT' ? 'lotOpening' : 'serialOpening')} />
                  : <TextField label={t('openingStock')} placeholder={t('stockExample', { quantity: 100 })} inputMode="decimal" autoComplete="off" {...register('initialStock')}
                      error={errors.initialStock?.message} />}
                {!product && tracking === 'NONE' && (
                  <Controller control={control} name="warehouseId" render={({ field }) => (
                    <WarehouseField companyId={companyId} label={t('openingWarehouse')} value={field.value} onChange={field.onChange}
                      error={errors.warehouseId?.message} />
                  )} />
                )}
                <TextField label={t('minStock')} required placeholder={t('stockExample', { quantity: 5 })} inputMode="decimal" autoComplete="off" {...register('minStock')}
                  error={errors.minStock?.message} />
                <TextField label={t('maxStockOptional')} placeholder={t('stockExample', { quantity: 200 })} inputMode="decimal" autoComplete="off" {...register('maxStock')}
                  error={errors.maxStock?.message} />
                <TextField label={t('location')} placeholder={t('locationExample')} autoComplete="off" {...register('location')} error={errors.location?.message} />
              </div>
            )}
          </>
        )}

        <h3>{common('businessInfo')}</h3>
        <div className={form.grid}>
          <Controller control={control} name="mainSupplierId" render={({ field }) => (
            <SupplierPicker companyId={companyId} currentName={product?.mainSupplierName ?? null} {...field}
              error={errors.mainSupplierId?.message} />
          )} />
          <SelectField label={doc('status')} required options={options(PRODUCT_STATUSES, PRODUCT_STATUS_LABELS)} {...register('status')}
            error={errors.status?.message} />
        </div>
        {isParent ? <p>{t('parentEditHint')}</p> : (
          <>
            <div className={styles.check}>
              <CheckboxField label={t('forSale')} {...register('availableForSale')} error={errors.availableForSale?.message} />
            </div>
            <div className={styles.check}>
              <CheckboxField label={t('forPurchase')} {...register('availableForPurchase')} error={errors.availableForPurchase?.message} />
            </div>
          </>
        )}

        <div className={form.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')} disabled={product !== undefined && !isDirty}>
            {product ? common('saveChanges') : t('saveItem')}
          </Button>
        </div>
      </form>
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
