import { faWandMagicSparkles } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { useId, useRef, useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { useAskAssistantMutation } from '@/apis/assistant/assistantApi'
import { AssistantPanel } from './AssistantPanel'
import { useAssistantAccess } from '@/hooks/access/assistantAccess'
import { historyOf, type Exchange } from '@/types/assistant'
import styles from './Assistant.module.css'

const t = translator('assistant')

const ERRORS = {
  403: t('noAccess'),
  503: t('unavailableRetry'),
}

/** The assistant's button and panel. Changing company starts a new conversation: the data belongs to another company. */
export function Assistant() {
  const companyId = useActiveCompanyId()
  const visible = useAssistantAccess()
  if (!visible || companyId === null) return null
  return <AssistantConversation key={companyId} companyId={companyId} />
}

/** The conversation lives only in memory: it survives navigating and closing the panel, not reloading the page. */
function AssistantConversation({ companyId }: { companyId: number }) {
  const [open, setOpen] = useState(false)
  const [exchanges, setExchanges] = useState<Exchange[]>([])
  const [ask, { isLoading }] = useAskAssistantMutation()
  const nextId = useRef(1)
  const busy = useRef(false)
  const buttonRef = useRef<HTMLButtonElement>(null)
  const panelId = useId()

  const close = () => {
    setOpen(false)
    buttonRef.current?.focus()
  }

  async function sendQuestion(question: string, retryId?: number) {
    const text = question.trim()
    if (!text || busy.current) return
    busy.current = true
    const id = retryId ?? nextId.current++
    const previous = exchanges.filter((exchange) => exchange.id !== id)
    setExchanges([...previous, { id, question: text }])
    let result: Partial<Exchange>
    try {
      result = { answer: await ask({ companyId, question: text, history: historyOf(previous) }).unwrap() }
    } catch (error) {
      result = { error: getErrorMessage(error, ERRORS) }
    }
    busy.current = false
    setExchanges((all) => all.map((exchange) => (exchange.id === id ? { ...exchange, ...result } : exchange)))
  }

  return (
    <>
      <button ref={buttonRef} type="button" className={styles.launcher} aria-expanded={open} aria-controls={panelId}
        onClick={() => setOpen((previous) => !previous)}>
        <FontAwesomeIcon icon={faWandMagicSparkles} aria-hidden="true" />
        <span>{t('title')}</span>
      </button>
      {open && (
        <AssistantPanel id={panelId} companyId={companyId} exchanges={exchanges} busy={isLoading} onAsk={sendQuestion}
          onClear={() => setExchanges([])} onClose={close} />
      )}
    </>
  )
}
