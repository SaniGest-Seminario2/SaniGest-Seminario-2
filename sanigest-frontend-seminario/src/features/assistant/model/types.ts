import type { Schemas } from '@/shared/api'

/** Contract of the assistant (the backend's docs/assistant-api.md). */

/** `complete: false`: the text is missing something (a name, a number); it is left typed so that the user completes it. */
export type Suggestion = Schemas['AssistantBodies.Suggestion']

export type Topic = Schemas['AssistantBodies.Topic']

export type AssistantCapabilities = Schemas['AssistantBodies.Capabilities']

export type AnswerOutcome = AssistantAnswer['outcome']

export type AssistantAnswer = Schemas['AssistantBodies.Answer']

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
