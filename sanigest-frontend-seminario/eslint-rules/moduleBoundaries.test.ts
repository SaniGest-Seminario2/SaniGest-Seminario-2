import { resolve } from 'node:path'
import { RuleTester } from 'eslint'
import tseslint from 'typescript-eslint'
import { describe, it } from 'vitest'
import { moduleBoundaries } from './moduleBoundaries.js'

RuleTester.describe = describe
RuleTester.it = it

const at = (path: string) => resolve('src', path)
const invalid = (filename: string, code: string) => ({ filename: at(filename), code, errors: [{ messageId: 'forbidden' }] })

new RuleTester({ languageOptions: { parser: tseslint.parser } }).run('module-boundaries', moduleBoundaries, {
  valid: [
    { filename: at('app/router.tsx'), code: "import { AppLayout } from '@/layouts/AppLayout'" },
    { filename: at('layouts/Header.tsx'), code: "import { logout } from '@/features/auth/keycloak'" },
    { filename: at('features/cash/CashPage.tsx'), code: "import { Button } from '@/shared/ui'; import { x } from './model/x'; import { useState } from 'react'" },
    { filename: at('features/cash/CashPage.tsx'), code: "import { invoicesApi } from '@/features/invoices/api/invoicesApi'" },
    { filename: at('features/auth/keycloak.ts'), code: "import { forgetLastCompany } from '../company/lastCompany'" },
    { filename: at('features/quotes/QuoteForm.tsx'), code: "import { SaleLinesFields } from '@/features/invoices/SaleLinesFields'" },
    { filename: at('pages/CustomerDetailPage.tsx'), code: "import { CustomerInvoices } from '@/features/sales/CustomerInvoices'" },
    { filename: at('main.tsx'), code: "void import('./mocks/browser')" },
  ],
  invalid: [
    invalid('shared/api/baseQuery.ts', "import { x } from '@/features/auth/authSlice'"),
    invalid('shared/api/baseQuery.ts', "import { x } from '../../features/auth/authSlice'"),
    invalid('features/cash/CashPage.tsx', "import { store } from '@/app/store'"),
    invalid('features/cash/CashPage.tsx', "import type { AppModule } from '@/layouts/modules'"),
    invalid('features/cash/CashPage.tsx', "void import('@/app/store')"),
    invalid('features/cash/CashPage.tsx', "type Store = import('@/app/store').AppStore"),
    invalid('features/cash/CashPage.tsx', "export { store } from '@/app/store'"),
    invalid('features/cash/CashPage.tsx', "export * from '@/app/store'"),
    invalid('features/invoices/InvoiceDetailPage.tsx', "import { useGetQuoteQuery } from '@/features/quotes/api/quotesApi'"),
    invalid('features/customers/model/types.ts', "import type { Sale } from '../../sales/model/types'"),
    invalid('features/cash/CashPage.tsx', "import { x } from '@/features/unlisted/x'"),
    invalid('features/unlisted/x.ts', "import { usePermission } from '@/features/company/usePermission'"),
    invalid('features/customers/CustomersListPage.tsx', "import { x } from '@/pages/CustomerDetailPage'"),
    invalid('pages/CustomerDetailPage.tsx', "import { x } from '@/layouts/Header'"),
    invalid('layouts/Header.tsx', "import { store } from '@/app/store'"),
    invalid('app/router.tsx', "import { server } from '@/test/server'"),
    invalid('features/company/usePermission.ts', "import { x } from '@/features/team/api/teamApi'"),
    invalid('features/auth/keycloak.ts', "import { x } from '../platform/platformApi'"),
  ],
})
