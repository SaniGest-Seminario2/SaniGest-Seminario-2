/** Contrato del asistente (docs/assistant-api.md del backend). */

/** `complete: false`: al texto le falta un dato (un nombre, un número); se deja escrito para que el usuario lo complete. */
export type Suggestion = { label: string; prompt: string; complete: boolean }

export type Topic = { id: string; name: string; suggestions: Suggestion[] }

export type AssistantCapabilities = {
  /** `false`: el servidor no tiene configurado el proveedor de IA. */
  available: boolean
  starters: Suggestion[]
  /** Solo los temas que permite el rol en la empresa activa. */
  topics: Topic[]
}

export type AnswerOutcome = 'ANSWERED' | 'NO_PERMISSION' | 'NO_DATA' | 'NOT_SUPPORTED' | 'OFF_TOPIC'

export type AssistantAnswer = {
  /** Texto plano. */
  answer: string
  outcome: AnswerOutcome
  links: { label: string; path: string }[]
  suggestions: Suggestion[]
}

export type HistoryMessage = { author: 'USER' | 'ASSISTANT'; text: string }

export type AskParams = { companyId: number; question: string; history: HistoryMessage[] }

/** Una pregunta con su respuesta o su error; sin ninguno de los dos, está en curso. */
export type Exchange = { id: number; question: string; answer?: AssistantAnswer; error?: string }

export const MAX_QUESTION = 1000
const MAX_HISTORY = 10
const MAX_HISTORY_TEXT = 4000

/** Contexto de la siguiente pregunta: los últimos intercambios respondidos, dentro de los límites del servidor. */
export function historyOf(exchanges: readonly Exchange[]): HistoryMessage[] {
  return exchanges
    .flatMap(({ question, answer }): HistoryMessage[] => answer
      ? [{ author: 'USER', text: question }, { author: 'ASSISTANT', text: answer.answer.slice(0, MAX_HISTORY_TEXT) }]
      : [])
    .slice(-MAX_HISTORY)
}
