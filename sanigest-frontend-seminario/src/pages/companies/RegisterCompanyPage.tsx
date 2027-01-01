import { zodResolver } from '@hookform/resolvers/zod'
import { useRef, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { selectCompany } from '@/services/company/lastCompany'
import { sessionApi } from '@/apis/session/sessionApi'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { ModuleChoicesField } from '@/components/companies/ModuleChoicesField'
import { suggestModules } from '@/services/company/suggestedModules'
import { translator } from '@/shared/i18n'
import { COMPANY_TYPE_LABELS, ECONOMIC_ACTIVITY_LABELS, type CompanyModule, type ModuleChoices } from '@/types/company'
import {
  Actions, Alert, Button, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, SelectField, TextField,
} from '@/components/ui'
import { countryName } from '@/shared/lib/countries'
import { municipalityOptions, provinceOptions } from '@/shared/lib/dominicanPlaces'
import { formatTaxId, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import formStyles from './RegisterCompanyPage.module.css'
import { useCreateCompanyMutation } from '@/apis/companies/companiesApi'
import {
  COMPANY_COUNTRIES, COMPANY_FORM_FIELDS, COMPANY_TYPES, companySchema, ECONOMIC_ACTIVITIES, type CompanyFormInput, type CompanyFormOutput,
} from '@/schemas/companies'

const t = translator('onboarding')
const common = translator('common')

const FORBIDDEN = t('registerForbidden')
const UNCERTAIN = t('registerUncertain')

const NO_PLACE = { province: '', municipality: '' }
const countryOptions = COMPANY_COUNTRIES.map((code) => ({ value: code, label: countryName(code) }))
const companyTypeOptions = COMPANY_TYPES.map((value) => ({ value, label: COMPANY_TYPE_LABELS[value] }))
const activityOptions = ECONOMIC_ACTIVITIES.map((value) => ({ value, label: ECONOMIC_ACTIVITY_LABELS[value] }))

/** The ones that exist and can be turned off, in the order they are shown. */
const OPTIONAL_MODULES = ['POS', 'WAREHOUSES', 'ASSISTANT'] as const satisfies readonly CompanyModule[]

export function RegisterCompanyPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const [createCompany, { isLoading }] = useCreateCompanyMutation()
  /** Only the ones the user touched: the rest follow the activity. */
  const [touchedModules, setTouchedModules] = useState<ModuleChoices>({})
  const [formError, setFormError] = useState<string | null>(null)
  // Synchronous lock against double submission: `isLoading` only changes on the next render, so two submits in a row
  // (double click, repeated Enter) would both get through. POST /companies is not idempotent: it would create two
  // companies.
  const submitting = useRef(false)
  const { control, register, handleSubmit, setError, setValue, getValues, trigger, formState: { errors } } = useForm<CompanyFormInput, unknown, CompanyFormOutput>({
    resolver: zodResolver(companySchema),
    defaultValues: {
      country: 'DO', name: '', legalName: '', taxId: '', companyType: 'PERSONA_JURIDICA', economicActivity: 'COMERCIO',
      email: '', province: '', municipality: '', address: '',
    },
  })

  const activity = useWatch({ control, name: 'economicActivity' })
  const suggested = suggestModules(activity)
  const modules: ModuleChoices = Object.fromEntries(
    OPTIONAL_MODULES.map((module) => [module, touchedModules[module] ?? suggested.includes(module)]))

  async function submit(values: CompanyFormOutput) {
    if (submitting.current) return
    submitting.current = true
    setFormError(null)
    try {
      // The currency is fixed for now (DOP); the backend validates it as an ISO code.
      const company = await createCompany({ ...values, currency: 'DOP', modules }).unwrap()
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

  // The company type decides which document is valid: it is revalidated if one was already typed.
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
    <OnboardingLayout title={t('registerTitle')} subtitle={t('registerSubtitle')}>
      <Panel as="article">
        {formError && <Alert variant="error">{formError}</Alert>}
        <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate className={s.form}>
          <div className={s.formGrid}>
            <SelectField label={common('country')} hint={t('countryHint')} required options={countryOptions} {...register('country')} error={errors.country?.message} />
            <TextField label={common('tradeName')} placeholder={t('nameExample')} required autoComplete="organization" {...register('name')} error={errors.name?.message} />
            <TextField label={common('legalName')} placeholder={t('legalNameExample')} hint={t('legalNameHint')} {...register('legalName')} error={errors.legalName?.message} />
            <TextField label={common('rncOrCedula')} placeholder={t('taxIdExample')} required inputMode="numeric" hint={t('taxIdHint')} {...taxIdField} error={errors.taxId?.message} />
            <SelectField label={common('companyType')} required options={companyTypeOptions} {...companyTypeField} error={errors.companyType?.message} />
            <SelectField label={common('economicActivity')} required options={activityOptions} {...register('economicActivity')} error={errors.economicActivity?.message} />
            <TextField label={t('companyEmail')} placeholder={t('emailExample')} required type="email" autoComplete="email" {...register('email')} error={errors.email?.message} />
            <SelectField label={common('province')} required options={provinceOptions(NO_PLACE)} error={errors.province?.message}
              {...register('province', { onChange: () => setValue('municipality', '') })} />
            <SelectField label={common('municipality')} required options={municipalityOptions(province, NO_PLACE)} {...register('municipality')} error={errors.municipality?.message} />
          </div>
          <TextField label={common('address')} placeholder={common('addressPlaceholder')} autoComplete="street-address" {...register('address')} error={errors.address?.message} />
          <ModuleChoicesField choices={modules}
            onChange={(module, enabled) => setTouchedModules((touched) => ({ ...touched, [module]: enabled }))} />
          <p className={formStyles.note}>{t('currency')}</p>
          <Actions>
            <LinkButton to="/" className={s.link}>{common('cancel')}</LinkButton>
            <Button type="submit" loading={isLoading} loadingText={t('registering')}>{t('registerCompany')}</Button>
          </Actions>
        </form>
      </Panel>
    </OnboardingLayout>
  )
}
