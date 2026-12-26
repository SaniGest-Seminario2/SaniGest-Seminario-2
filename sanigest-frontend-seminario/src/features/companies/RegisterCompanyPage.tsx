import { zodResolver } from '@hookform/resolvers/zod'
import { useRef, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useAppDispatch } from '@/app/hooks'
import { selectCompany } from '@/features/company/lastCompany'
import { sessionApi } from '@/features/session/sessionApi'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { COMPANY_TYPE_LABELS, ECONOMIC_ACTIVITY_LABELS } from '@/shared/types/company'
import {
  Actions, Alert, Button, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, SelectField, TextField,
} from '@/shared/ui'
import { municipalityOptions, provinceOptions } from '@/shared/lib/dominicanPlaces'
import { formatTaxId, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import formStyles from './RegisterCompanyPage.module.css'
import { useCreateCompanyMutation } from './companiesApi'
import {
  COMPANY_FORM_FIELDS, COMPANY_TYPES, companySchema, ECONOMIC_ACTIVITIES, type CompanyFormInput, type CompanyFormOutput,
} from './companySchema'

const FORBIDDEN = 'Tu correo debe estar verificado y tu cuenta activa para crear una empresa.'
const UNCERTAIN = 'No pudimos confirmar si la empresa se creó. Revisa tus empresas antes de intentarlo otra vez.'

const NO_PLACE = { province: '', municipality: '' }
const companyTypeOptions = COMPANY_TYPES.map((value) => ({ value, label: COMPANY_TYPE_LABELS[value] }))
const activityOptions = ECONOMIC_ACTIVITIES.map((value) => ({ value, label: ECONOMIC_ACTIVITY_LABELS[value] }))

export function RegisterCompanyPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const [createCompany, { isLoading }] = useCreateCompanyMutation()
  const [formError, setFormError] = useState<string | null>(null)
  // Candado síncrono contra el doble envío: `isLoading` solo cambia en el siguiente render, así que dos submits seguidos
  // (doble clic, Enter repetido) pasarían ambos. POST /companies no es idempotente: crearía dos empresas.
  const submitting = useRef(false)
  const { control, register, handleSubmit, setError, setValue, getValues, trigger, formState: { errors } } = useForm<CompanyFormInput, unknown, CompanyFormOutput>({
    resolver: zodResolver(companySchema),
    defaultValues: {
      name: '', legalName: '', taxId: '', companyType: 'PERSONA_JURIDICA', economicActivity: 'COMERCIO',
      email: '', province: '', municipality: '', address: '',
    },
  })

  async function submit(values: CompanyFormOutput) {
    if (submitting.current) return
    submitting.current = true
    setFormError(null)
    try {
      // La moneda es fija por ahora (DOP); el backend la valida como código ISO.
      const company = await createCompany({ ...values, currency: 'DOP' }).unwrap()
      selectCompany(dispatch, company.id)
      navigate('/companies/plan', { replace: true })
    } catch (error) {
      if (isUncertainWrite(error)) {
        setFormError(UNCERTAIN)
        dispatch(sessionApi.util.invalidateTags(['MyCompanies']))
      } else if (isApiError(error) && error.status === 403) {
        setFormError(FORBIDDEN)
      } else {
        setFormError(applyServerErrors(error, setError, COMPANY_FORM_FIELDS))
      }
    } finally {
      submitting.current = false
    }
  }

  // El tipo de empresa decide qué documento vale: se revalida si ya se escribió uno.
  const companyTypeField = register('companyType', {
    onChange: () => { if (getValues('taxId').trim() !== '') void trigger('taxId') },
  })
  const taxIdField = register('taxId', {
    onBlur: (event: { target: { value: string } }) => {
      if (isValidTaxId(event.target.value)) setValue('taxId', formatTaxId(event.target.value), { shouldDirty: true })
    },
  })

  const province = useWatch({ control, name: 'province' })

  return (
    <OnboardingLayout title="Registra tu empresa" subtitle="Completa los datos básicos de tu negocio.">
      <Panel as="article">
        {formError && <Alert variant="error">{formError}</Alert>}
        <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate className={s.form}>
          <div className={s.formGrid}>
            <TextField label="Nombre comercial" placeholder="Ej.: Ferretería El Progreso" required autoComplete="organization" {...register('name')} error={errors.name?.message} />
            <TextField label="Razón social" placeholder="Ej.: Ferretería El Progreso SRL" hint="Si la dejas vacía se usa el nombre comercial." {...register('legalName')} error={errors.legalName?.message} />
            <TextField label="RNC o cédula" placeholder="000-00000-0 o 000-0000000-0" required inputMode="numeric" hint="Persona jurídica: RNC (9 dígitos). Persona física: cédula (11) o RNC." {...taxIdField} error={errors.taxId?.message} />
            <SelectField label="Tipo de empresa" required options={companyTypeOptions} {...companyTypeField} error={errors.companyType?.message} />
            <SelectField label="Actividad económica" required options={activityOptions} {...register('economicActivity')} error={errors.economicActivity?.message} />
            <TextField label="Correo de empresa" placeholder="info@tuempresa.com.do" required type="email" autoComplete="email" {...register('email')} error={errors.email?.message} />
            <SelectField label="Provincia" required options={provinceOptions(NO_PLACE)} error={errors.province?.message}
              {...register('province', { onChange: () => setValue('municipality', '') })} />
            <SelectField label="Municipio" required options={municipalityOptions(province, NO_PLACE)} {...register('municipality')} error={errors.municipality?.message} />
          </div>
          <TextField label="Dirección" placeholder="Calle, número y sector" autoComplete="street-address" {...register('address')} error={errors.address?.message} />
          <p className={formStyles.note}>Moneda: DOP — Peso dominicano.</p>
          <Actions>
            <LinkButton to="/" className={s.link}>Cancelar</LinkButton>
            <Button type="submit" loading={isLoading} loadingText="Registrando…">Registrar empresa</Button>
          </Actions>
        </form>
      </Panel>
    </OnboardingLayout>
  )
}
