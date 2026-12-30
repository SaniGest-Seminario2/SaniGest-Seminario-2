import { baseApi, companyPath } from '@/shared/api'
import { language, LOCALES } from '@/shared/i18n'
import type { AskParams, AssistantAnswer, AssistantCapabilities } from '../model/types'

/** Mayor que el límite del gateway para el asistente (65 s): consulta varios servicios y a la IA antes de responder. */
const ASK_TIMEOUT_MS = 70_000

/** Los temas y las respuestas los escribe el servidor. Sin idioma, en español. */
const LANGUAGE = language === 'en' ? { language: LOCALES.en } : undefined

/** Asistente (assistant-service por el gateway, docs/assistant-api.md del backend). */
export const assistantApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getAssistantCapabilities: build.query<AssistantCapabilities, { companyId: number }>({
      query: ({ companyId }) => ({ url: companyPath(companyId, '/assistant/capabilities'), params: LANGUAGE }),
      // Los temas dependen de los permisos: si cambian, se vuelven a pedir.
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
