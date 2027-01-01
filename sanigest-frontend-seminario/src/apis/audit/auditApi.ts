import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import type { AuditLogEntry, AuditLogQuery } from '@/types/audit'

/** Read only: each service records its own actions, and nobody edits them. It requires `AUDIT_READ`. */
export const auditApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Newest first. Without days, the last year. */
    getAuditLog: build.query<Page<AuditLogEntry>, AuditLogQuery>({
      query: ({ companyId, ...filters }) => ({
        url: companyPath(companyId, '/audit'),
        params: Object.fromEntries(Object.entries(filters).filter(([, value]) => value !== undefined)),
      }),
    }),
  }),
})

export const { useGetAuditLogQuery } = auditApi
