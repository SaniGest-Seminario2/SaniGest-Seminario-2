import { createBrowserRouter, Outlet, type RouteObject } from 'react-router'
import { SessionGate } from '@/features/session/SessionGate'
import { RegisterCompanyPage } from '@/features/companies/RegisterCompanyPage'
import { NewCustomerPage } from '@/features/customers/NewCustomerPage'
import { SuppliersRoute } from '@/features/suppliers/NewSupplierPage'
import { SupplierComingSoonRoute, SuppliersListRoute } from '@/features/suppliers/SuppliersListPage'
import { AcceptInvitationPage } from '@/features/invitations/AcceptInvitationPage'
import { MyInvitationsPage } from '@/features/invitations/MyInvitationsPage'
import { SelectCompanyPage } from '@/features/onboarding/SelectCompanyPage'
import { WelcomePage } from '@/features/onboarding/WelcomePage'
import { CompanySettingsRoute } from '@/features/company-settings/CompanySettingsTab'
import { CompanyTab } from '@/features/team/CompanyTab'
import { InvitationsTab } from '@/features/team/InvitationsTab'
import { MembersTab } from '@/features/team/MembersTab'
import { TeamIndexRedirect, TeamPage } from '@/features/team/TeamPage'
import { AppLayout } from '@/layouts/AppLayout'
import { NotFoundPage, ProfilePage } from '@/pages/pages'
import { RequireAnyPermission, RequireCompany, RequirePermission, RootRedirect } from './guards'

/** Exportadas para montarlas con `createMemoryRouter` en los tests. */
export const routes: RouteObject[] = [
  {
    element: <SessionGate><Outlet /></SessionGate>,
    children: [
      { index: true, element: <RootRedirect /> },
      // Onboarding: OnboardingLayout, sin empresa activa.
      { path: 'welcome', element: <WelcomePage /> },
      { path: 'select-company', element: <SelectCompanyPage /> },
      { path: 'companies/new', element: <RegisterCompanyPage /> },
      { path: 'invitations', element: <MyInvitationsPage /> },
      { path: 'invitations/accept', element: <AcceptInvitationPage /> },
      // Con empresa activa: AppLayout. (AuthLayout: solo sesión expirada y errores del arranque, en SessionGate.)
      {
        element: <RequireCompany />,
        children: [
          {
            element: <AppLayout />,
            children: [
              { path: 'profile', element: <ProfilePage /> },
              {
                path: 'team',
                element: (
                  <RequireAnyPermission permissions={['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ']}><TeamPage /></RequireAnyPermission>
                ),
                children: [
                  { index: true, element: <TeamIndexRedirect /> },
                  { path: 'company', element: <RequirePermission permission="COMPANY_READ"><CompanyTab /></RequirePermission> },
                  // Detrás de VITE_FEATURE_COMPANY_SETTINGS: con el flag apagado responde "Página no encontrada".
                  { path: 'settings', element: <CompanySettingsRoute /> },
                  { path: 'members', element: <RequirePermission permission="MEMBERS_READ"><MembersTab /></RequirePermission> },
                  { path: 'invitations', element: <RequirePermission permission="INVITATIONS_READ"><InvitationsTab /></RequirePermission> },
                ],
              },
              { path: 'customers/new', element: <RequirePermission permission="CUSTOMERS_CREATE"><NewCustomerPage /></RequirePermission> },
              // Detrás de VITE_FEATURE_SUPPLIERS: con el flag apagado responde "Página no encontrada".
              { path: 'suppliers', element: <SuppliersListRoute /> },
              { path: 'suppliers/new', element: <SuppliersRoute /> },
              { path: 'suppliers/:supplierId', element: <SupplierComingSoonRoute /> },
              { path: 'suppliers/:supplierId/edit', element: <SupplierComingSoonRoute edit /> },
            ],
          },
        ],
      },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

export function createAppRouter() {
  return createBrowserRouter(routes)
}
