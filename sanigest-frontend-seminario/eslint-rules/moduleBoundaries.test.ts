import { resolve } from 'node:path'
import { RuleTester } from 'eslint'
import tseslint from 'typescript-eslint'
import { describe, it } from 'vitest'
import { moduleBoundaries } from './moduleBoundaries.js'

RuleTester.describe = describe
RuleTester.it = it

const at = (path: string) => resolve('src', path)
const valid = (filename: string, code: string) => ({ filename: at(filename), code })
const invalid = (filename: string, code: string) => ({ filename: at(filename), code, errors: [{ messageId: 'forbidden' }] })

new RuleTester({ languageOptions: { parser: tseslint.parser } }).run('module-boundaries', moduleBoundaries, {
  valid: [
    valid('routers/router.tsx', "import { AppLayout } from '@/layouts/AppLayout'"),
    valid('layouts/Header.tsx', "import { logout } from '@/services/auth/keycloak'"),
    valid('pages/cash/CashPage.tsx', "import { Button } from '@/components/ui'; import { x } from './x'; import { useState } from 'react'"),
    valid('pages/customers/CustomerDetailPage.tsx', "import { CustomerInvoices } from '@/components/sales/CustomerInvoices'"),
    valid('apis/cash/cashApi.ts', "import { invoicesApi } from '../invoices/invoicesApi'"),
    valid('components/quotes/QuoteForm.tsx', "import { SaleLinesFields } from '@/components/invoices/SaleLinesFields'"),
    valid('services/auth/keycloak.ts', "import { setRefreshHandler } from '@/apis/client'; import { forgetLastCompany } from '../company/lastCompany'"),
    valid('apis/client/baseQuery.ts', "import { selectAccessToken } from '@/store/slices/authSlice'"),
    valid('store/store.ts', "import { baseApi } from '@/apis/client/baseApi'"),
    valid('types/moneyAccounts.ts', "import type { Schemas } from './api'"),
    valid('schemas/receptions.ts', "import type { PurchaseDetail } from '@/types/purchases'"),
    valid('main.tsx', "void import('./mocks/browser')"),
  ],
  invalid: [
    // Against the layers, however it is written.
    invalid('shared/lib/money.ts', "import { x } from '@/services/invoices/stockAvailability'"),
    invalid('shared/lib/money.ts', "import { x } from '../../services/invoices/stock'"),
    invalid('types/invoices.ts', "import type { x } from '@/services/invoices/stockAvailability'"),
    invalid('services/cash/cashMath.ts', "import { cashApi } from '@/apis/cash/cashApi'"),
    invalid('apis/client/baseQuery.ts', "import { store } from '@/store/store'"),
    invalid('hooks/common/useToast.ts', "import { Alert } from '@/components/ui'"),
    invalid('components/cash/CashGuard.tsx', "import { x } from '@/pages/cash/CashPage'"),
    invalid('pages/cash/CashPage.tsx', "import type { AppModule } from '@/layouts/modules'"),
    invalid('pages/cash/CashPage.tsx', "void import('@/routers/router')"),
    invalid('pages/cash/CashPage.tsx', "type Store = import('@/store/store').AppStore"),
    invalid('pages/cash/CashPage.tsx', "export { store } from '@/store/store'"),
    invalid('pages/cash/CashPage.tsx', "export * from '@/store/store'"),
    invalid('layouts/Header.tsx', "import { routes } from '@/routers/router'"),
    invalid('routers/router.tsx', "import { server } from '@/test/server'"),
    invalid('helpers/x.ts', "import { x } from '@/shared/lib/money'"),
    // Against the order of the modules.
    invalid('hooks/company/usePermission.ts', "import { x } from '@/apis/team/teamApi'"),
    invalid('services/auth/keycloak.ts', "import { x } from '../platform/x'"),
    invalid('components/invoices/InvoiceForm.tsx', "import { useGetQuoteQuery } from '@/apis/quotes/quotesApi'"),
    invalid('types/customers.ts', "import type { Sale } from './sales'"),
    invalid('types/moneyAccounts.ts', "import type { MovementType } from './movements'"),
    invalid('types/documents.ts', "import type { InvoiceDetail } from './invoices'"),
    invalid('components/common/ListPanel.tsx', "import { x } from '@/components/invoices/InvoiceForm'"),
    invalid('components/cash/CashGuard.tsx', "import { x } from '@/components/unlisted/x'"),
    invalid('components/unlisted/x.tsx', "import { usePermission } from '@/hooks/company/usePermission'"),
    invalid('pages/customers/CustomersListPage.tsx', "import { x } from '@/pages/sales/SalesListPage'"),
  ],
})
