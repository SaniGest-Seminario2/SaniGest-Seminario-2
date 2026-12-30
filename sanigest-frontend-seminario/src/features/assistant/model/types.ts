/** Contract of the assistant (the backend's docs/assistant-api.md). */

/** `complete: false`: the text is missing something (a name, a number); it is left typed so that the user completes it. */
export type Suggestion = { label: string; prompt: string; complete: boolean }

export type Topic = { id: string; name: string; suggestions: Suggestion[] }

export type AssistantCapabilities = {
  /** `false`: the server does not have the AI provider configured. */
  available: boolean
  starters: Suggestion[]
  /** Only the topics the role allows in the active company. */
  topics: Topic[]
}

export type AnswerOutcome = 'ANSWERED' | 'NO_PERMISSION' | 'NO_DATA' | 'NOT_SUPPORTED' | 'OFF_TOPIC'

export type AssistantAnswer = {
  /** Plain text. */
  answer: string
  outcome: AnswerOutcome
  links: { label: string; path: string }[]
  suggestions: Suggestion[]
}

export type HistoryMessage = { author: 'USER' | 'ASSISTANT'; text: string }

export type AskParams = { companyId: number; question: string; history: HistoryMessage[] }

/** A question with its answer or its error; without either of the two, it is in progress. */
export type Exchange = { id: number; question: string; answer?: AssistantAnswer; error?: string }

export const MAX_QUESTION = 1000
const MAX_HISTORY = 10
const MAX_HISTORY_TEXT = 4000

/** Context of the next question: the last answered exchanges, within the server's limits. */
export function historyOf(exchanges: readonly Exchange[]): HistoryMessage[] {
  return exchanges
    .flatMap(({ question, answer }): HistoryMessage[] => answer
      ? [{ author: 'USER', text: question }, { author: 'ASSISTANT', text: answer.answer.slice(0, MAX_HISTORY_TEXT) }]
      : [])
    .slice(-MAX_HISTORY)
}
