import type es from '../es/assistant'
import type { Translation } from '../translation'

export default {
  title: 'Assistant',
  noAccess: 'You no longer have access to this company.',
  unavailableRetry: 'The assistant isn’t available right now. Try again in a few minutes.',
  unavailable: 'The assistant isn’t available right now.',
  whatToAsk: 'What can I ask?',
  newConversation: 'New conversation',
  close: 'Close assistant',
  welcome: 'Hi. I answer questions about your company’s data, within what your role allows.',
  conversation: 'Conversation',
  yourQuestion: 'Your question',
  typeQuestion: 'Type your question…',
  send: 'Send question',
  warning: 'Answers come from a third-party AI: confirm important data on its own screen and don’t enter cédulas or contact details.',
  topics: 'With your role you can ask about:',
  you: 'You:',
  thinking: 'Looking it up…',
  answerFrom: 'Assistant:',
  youCanAsk: 'You can ask me:',
} satisfies Translation<typeof es>
