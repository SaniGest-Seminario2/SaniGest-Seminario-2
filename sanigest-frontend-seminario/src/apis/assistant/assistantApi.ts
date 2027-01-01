import { baseApi, companyPath } from '@/apis/client'
import { language, LOCALES } from '@/shared/i18n'
import type { AskParams, AssistantAnswer, AssistantCapabilities } from '@/types/assistant'

/** Greater than the gateway's limit for the assistant (65 s): it queries several services and the AI before answering. */
const ASK_TIMEOUT_MS = 70_000

/** The server writes the topics and the answers. Without a language, in Spanish. */
const LANGUAGE = language === 'en' ? { language: LOCALES.en } : undefined

/** Assistant (assistant-service through the gateway, the backend's docs/assistant-api.md). */
export const assistantApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getAssistantCapabilities: build.query<AssistantCapabilities, { companyId: number }>({
      query: ({ companyId }) => ({ url: companyPath(companyId, '/assistant/capabilities'), params: LANGUAGE }),
      // The topics depend on the permissions: if they change, they are requested again.
      providesTags: ['Permissions'],
    }),
    askAssistant: build.mutation<AssistantAnswer, AskParams>({
      query: ({ companyId, ...body }) => ({
        url: companyPath(companyId, '/assistant/ask'), method: 'POST', body: { ...body, ...LANGUAGE }, timeout: ASK_TIMEOUT_MS,
      }),
    }),
  }),
})

export const { useAskAssistantMutation, useGetAssistantCapabilitiesQuery } = assistantApi
