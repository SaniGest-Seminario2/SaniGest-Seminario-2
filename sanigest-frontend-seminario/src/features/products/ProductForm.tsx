import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, type ReactNode } from 'react'
import { Controller, useForm, useWatch, type UseFormSetError } from 'react-hook-form'
import { FormNotice } from '@/shared/components/FormNotice'
import { Indicators } from '@/shared/components/Indicators'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Button, CheckboxField, FormField, MoneyInput, Panel, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { toProductFormValues } from './model/mappers'
import { calculatePricing, formatMargin, isBelowCost } from './model/pricing'
import {
  DESCRIPTION_MAX, INVENTORY_DEFAULTS, PRODUCT_FORM_DEFAULTS, productSchema, type ProductFormInput, type ProductFormOutput,
} from './model/schemas'
import {
  categoriesOf, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_STATUSES, PRODUCT_TYPE_LABELS, PRODUCT_TYPES,
  PRODUCT_UNIT_LABELS, TAX_OPTION_LABELS, TAX_OPTIONS, taxRateOf, unitsOf, type ProductDetail, type ProductType,
} from './model/types'
import { useQuantityDecimals } from './model/useQuantityDecimals'
import { SupplierPicker } from './SupplierPicker'
import styles from './ProductForm.module.css'

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

type ProductFormProps = {
  companyId: number
  /** Artículo que se edita; sin él, es un alta. */
  product?: ProductDetail
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (values: ProductFormOutput, setError: UseFormSetError<ProductFormInput>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` intercepta la navegación y pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-articulo` de la maqueta: los mismos campos y reglas para el alta y la edición. */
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

  const [type, category, unit, trackInventory] = useWatch({ control, name: ['type', 'category', 'unit', 'trackInventory'] })
  const [cost, price, taxRate] = useWatch({ control, name: ['cost', 'price', 'taxRate'] })
  const pricing = calculatePricing({ cost, price, taxRate: taxRateOf(taxRate) })
  const isProduct = type === 'PRODUCT'
  const currentStock = formatQuantity(product?.currentStock ?? '0')
  const hasStock = currentStock !== '0'

  /** Solo en el alta: cada tipo tiene sus categorías y unidades, y un servicio no lleva código de barras ni inventario. */
  function changeType(next: ProductType) {
    const current = getValues('category')
    const changes: Partial<ProductFormInput> = {
      ...INVENTORY_DEFAULTS,
      trackInventory: next === 'PRODUCT',
      barcode: '',
      unit: unitsOf(next)[0],
      // "Otros" vale para ambos tipos.
      category: current !== '' && categoriesOf(next).includes(current) ? current : '',
    }
    for (const [field, value] of Object.entries(changes)) {
      setValue(field as keyof ProductFormInput, value, { shouldDirty: true })
    }
    clearErrors(Object.keys(changes) as (keyof ProductFormInput)[])
  }

  return (
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>{product ? 'Editar artículo' : 'Nuevo artículo'}</h2>

        <h3>Información general</h3>
        <div className={styles.grid}>
          {/* En la edición no se registra: react-hook-form descarta el valor de un control deshabilitado. */}
          <SelectField label="Tipo de artículo" required options={options(PRODUCT_TYPES, PRODUCT_TYPE_LABELS)} error={errors.type?.message}
            {...(product ? { value: type, disabled: true }
              : register('type', { onChange: (event: { target: { value: ProductType } }) => changeType(event.target.value) }))} />
          <TextField label="Nombre" placeholder="Ej.: Papel bond A4" required autoComplete="off" {...register('name')} error={errors.name?.message} />
          <TextField label="SKU" placeholder="Ej.: PAP-001" autoComplete="off" hint="Si lo dejas vacío, se genera automáticamente." {...register('sku')}
            error={errors.sku?.message} />
          {/* Con `value`: las opciones cambian con el tipo y el navegador elegiría otra por su cuenta. */}
          <SelectField label="Categoría" required {...register('category')} value={category} error={errors.category?.message}
            options={[{ value: '', label: 'Seleccionar categoría' }, ...options(categoriesOf(type), PRODUCT_CATEGORY_LABELS)]} />
          {isProduct && (
            <TextField label="Código de barras" placeholder="Ej.: 7460000001234" autoComplete="off" {...register('barcode')} error={errors.barcode?.message} />
          )}
          <SelectField label="Unidad de medida" required options={options(unitsOf(type), PRODUCT_UNIT_LABELS)} {...register('unit')} value={unit}
            error={errors.unit?.message} />
        </div>
        <div className={styles.notes}>
          <TextAreaField label="Descripción" placeholder="Marca, medidas, presentación u otros detalles" rows={3} maxLength={DESCRIPTION_MAX} {...register('description')}
            error={errors.description?.message} />
        </div>

        <h3 className={styles.section}>Información financiera</h3>
        <div className={styles.grid}>
          <Controller control={control} name="cost" render={({ field }) => (
            <MoneyInput label="Costo de adquisición o estimado (RD$)" required showPrefix={false} {...field} error={errors.cost?.message} />
          )} />
          <Controller control={control} name="price" render={({ field }) => (
            <MoneyInput label="Precio de venta sin ITBIS (RD$)" required showPrefix={false} allowEmpty {...field}
              error={errors.price?.message} />
          )} />
          <SelectField label="ITBIS" required options={options(TAX_OPTIONS, TAX_OPTION_LABELS)} {...register('taxRate')} error={errors.taxRate?.message} />
          <FormField label="Precio final">
            {({ id }) => <output id={id} className={styles.finalPrice}>{formatMoney(pricing.finalPrice)}</output>}
          </FormField>
        </div>
        <Indicators pair items={[
          { label: 'Beneficio bruto unitario', value: formatMoney(pricing.grossProfit) },
          { label: 'Margen bruto estimado', value: formatMargin(pricing.grossMargin) },
        ]} />
        <p className={styles.warning} role="status">
          {price !== '' && isBelowCost(price, cost) && 'El precio está por debajo del costo.'}
        </p>

        {isProduct && (
          <section>
            <h3 className={styles.section}>Control de inventario</h3>
            <div className={styles.check}>
              {product && product.trackInventory && hasStock
                ? <CheckboxField label="Controlar existencias" checked disabled readOnly error={errors.trackInventory?.message}
                    hint="No se puede desactivar mientras haya existencias." />
                : <CheckboxField label="Controlar existencias" {...register('trackInventory')} error={errors.trackInventory?.message} />}
            </div>
            {trackInventory && (
              <div className={styles.grid}>
                {product
                  ? <TextField label="Existencia actual" value={currentStock} readOnly
                      hint="Solo cambia con movimientos de inventario." />
                  : <TextField label="Existencia inicial" placeholder="Ej.: 100" inputMode="decimal" autoComplete="off" {...register('initialStock')}
                      error={errors.initialStock?.message} />}
                <TextField label="Stock mínimo" required placeholder="Ej.: 5" inputMode="decimal" autoComplete="off" {...register('minStock')}
                  error={errors.minStock?.message} />
                <TextField label="Stock máximo (opcional)" placeholder="Ej.: 200" inputMode="decimal" autoComplete="off" {...register('maxStock')}
                  error={errors.maxStock?.message} />
                <TextField label="Ubicación" placeholder="Ej.: Pasillo 1, tramo B" autoComplete="off" {...register('location')} error={errors.location?.message} />
              </div>
            )}
          </section>
        )}

        <h3 className={styles.section}>Información comercial</h3>
        <div className={styles.grid}>
          <Controller control={control} name="mainSupplierId" render={({ field }) => (
            <SupplierPicker companyId={companyId} currentName={product?.mainSupplierName ?? null} {...field}
              error={errors.mainSupplierId?.message} />
          )} />
          <SelectField label="Estado" required options={options(PRODUCT_STATUSES, PRODUCT_STATUS_LABELS)} {...register('status')}
            error={errors.status?.message} />
        </div>
        <div className={styles.check}>
          <CheckboxField label="Disponible para ventas" {...register('availableForSale')} error={errors.availableForSale?.message} />
        </div>
        <div className={styles.check}>
          <CheckboxField label="Disponible para compras" {...register('availableForPurchase')} error={errors.availableForPurchase?.message} />
        </div>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
          <Button type="submit" loading={saving} loadingText="Guardando…" disabled={product !== undefined && !isDirty}>
            {product ? 'Guardar cambios' : 'Guardar artículo'}
          </Button>
        </div>
      </form>
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
