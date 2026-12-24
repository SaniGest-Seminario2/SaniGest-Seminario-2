import { faWandMagicSparkles } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { useId, useRef, useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { useAskAssistantMutation } from './api/assistantApi'
import { AssistantPanel } from './AssistantPanel'
import { useAssistantAccess } from './model/assistantAccess'
import { historyOf, type Exchange } from './model/types'
import styles from './Assistant.module.css'

const ERRORS = {
  403: 'Ya no tienes acceso a esta empresa.',
  503: 'El asistente no está disponible en este momento. Intenta de nuevo en unos minutos.',
}

/** Botón y panel del asistente. Cambiar de empresa empieza una conversación nueva: los datos son de otra empresa. */
export function Assistant() {
  const companyId = useAppSelector(selectActiveCompanyId)
  const visible = useAssistantAccess()
  if (!visible || companyId === null) return null
  return <Conversation key={companyId} companyId={companyId} />
}

/** La conversación vive solo en memoria: sobrevive a navegar y a cerrar el panel, no a recargar la página. */
function Conversation({ companyId }: { companyId: number }) {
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

  async function send(question: string, retryId?: number) {
    const text = question.trim()
    if (!text || busy.current) return
    busy.current = true
    const id = retryId ?? nextId.current++
    const previous = exchanges.filter((e) => e.id !== id)
    setExchanges([...previous, { id, question: text }])
    let result: Partial<Exchange>
    try {
      result = { answer: await ask({ companyId, question: text, history: historyOf(previous) }).unwrap() }
    } catch (error) {
      result = { error: getErrorMessage(error, ERRORS) }
    }
    busy.current = false
    setExchanges((all) => all.map((e) => (e.id === id ? { ...e, ...result } : e)))
  }

  return (
    <>
      <button ref={buttonRef} type="button" className={styles.launcher} aria-expanded={open} aria-controls={panelId}
        onClick={() => setOpen((v) => !v)}>
        <FontAwesomeIcon icon={faWandMagicSparkles} aria-hidden="true" />
        <span>Asistente</span>
      </button>
      {open && (
        <AssistantPanel id={panelId} companyId={companyId} exchanges={exchanges} busy={isLoading} onAsk={send}
          onClear={() => setExchanges([])} onClose={close} />
      )}
    </>
  )
}
