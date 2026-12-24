import { faArrowUp, faCircleQuestion, faRotateLeft, faXmark } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { Link } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { Alert, Button, Spinner } from '@/shared/ui'
import { useGetAssistantCapabilitiesQuery } from './api/assistantApi'
import { MAX_QUESTION, type Exchange, type Suggestion, type Topic } from './model/types'
import styles from './Assistant.module.css'

type PanelProps = {
  id: string
  companyId: number
  exchanges: readonly Exchange[]
  busy: boolean
  /** `retryId` repite una pregunta fallida en su lugar. */
  onAsk: (question: string, retryId?: number) => void
  onClear: () => void
  onClose: () => void
}

/** Panel lateral no modal: se puede seguir usando la pantalla mientras se pregunta. */
export function AssistantPanel({ id, companyId, exchanges, busy, onAsk, onClear, onClose }: PanelProps) {
  const { data, error, isLoading, refetch } = useGetAssistantCapabilitiesQuery({ companyId }, { refetchOnMountOrArgChange: true })
  const [draft, setDraft] = useState('')
  const [showTopics, setShowTopics] = useState(false)
  const inputRef = useRef<HTMLTextAreaElement>(null)
  const endRef = useRef<HTMLDivElement>(null)
  const titleId = useId()
  const available = data?.available ?? false
  const empty = exchanges.length === 0

  useEffect(() => { inputRef.current?.focus() }, [])
  // Con llaves: en navegadores recientes scrollIntoView devuelve una promesa, que React tomaría por la limpieza.
  useEffect(() => { endRef.current?.scrollIntoView?.({ block: 'end' }) }, [exchanges])

  function submit(question: string) {
    if (!question.trim() || busy || !available) return
    setShowTopics(false)
    setDraft('')
    onAsk(question)
  }

  /** Una sugerencia incompleta se deja escrita, con el cursor al final, para que el usuario ponga el dato. */
  function choose({ prompt, complete }: Suggestion) {
    if (complete) {
      submit(prompt)
      return
    }
    setShowTopics(false)
    setDraft(prompt)
    const input = inputRef.current
    if (!input) return
    input.value = prompt
    input.focus()
    input.setSelectionRange(prompt.length, prompt.length)
  }

  function onPanelKeyDown(event: KeyboardEvent) {
    if (event.key === 'Escape') onClose()
  }
  function onInputKeyDown(event: KeyboardEvent) {
    if (event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing) return
    event.preventDefault()
    submit(draft)
  }

  return (
    <section id={id} role="dialog" aria-labelledby={titleId} className={styles.panel} onKeyDown={onPanelKeyDown}>
      <header className={styles.header}>
        <h2 id={titleId}>Asistente</h2>
        <button type="button" className={styles.iconButton} aria-pressed={showTopics} onClick={() => setShowTopics((v) => !v)}>
          <FontAwesomeIcon icon={faCircleQuestion} aria-hidden="true" /> ¿Qué puedo preguntar?
        </button>
        {!empty && (
          <button type="button" className={styles.iconButton} aria-label="Nueva conversación" title="Nueva conversación"
            disabled={busy} onClick={onClear}>
            <FontAwesomeIcon icon={faRotateLeft} aria-hidden="true" />
          </button>
        )}
        <button type="button" className={styles.iconButton} aria-label="Cerrar asistente" onClick={onClose}>
          <FontAwesomeIcon icon={faXmark} aria-hidden="true" />
        </button>
      </header>

      <div className={styles.body}>
        {isLoading && <Spinner />}
        {error && !data && (
          <Alert variant="error">
            {getErrorMessage(error)} <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
          </Alert>
        )}
        {data && !available && <Alert>El asistente todavía no está configurado en este servidor.</Alert>}
        {data && (showTopics
          ? <Topics topics={data.topics} disabled={busy || !available} onChoose={choose} />
          : empty && (
            <div className={styles.welcome}>
              <p>Hola. Respondo preguntas sobre los datos de tu empresa, según lo que permite tu rol.</p>
              <Suggestions items={data.starters} disabled={busy || !available} onChoose={choose} />
            </div>
          ))}
        <div role="log" aria-label="Conversación" hidden={showTopics || empty}>
          {exchanges.map((exchange) => (
            <Message key={exchange.id} exchange={exchange} busy={busy} onChoose={choose} onNavigate={closeOnSmallScreen(onClose)}
              onRetry={() => onAsk(exchange.question, exchange.id)} />
          ))}
          <div ref={endRef} />
        </div>
      </div>

      <form className={styles.composer} onSubmit={(event) => { event.preventDefault(); submit(draft) }}>
        <textarea ref={inputRef} rows={2} value={draft} maxLength={MAX_QUESTION} aria-label="Tu pregunta"
          placeholder="Escribe tu pregunta…" onChange={(event) => setDraft(event.target.value)} onKeyDown={onInputKeyDown} />
        <button type="submit" className={styles.send} aria-label="Enviar pregunta" disabled={busy || !available || !draft.trim()}>
          <FontAwesomeIcon icon={faArrowUp} aria-hidden="true" />
        </button>
        <small>
          Responde una IA de un proveedor externo: confirma los datos importantes en su pantalla y no escribas cédulas ni
          datos de contacto.
        </small>
      </form>
    </section>
  )
}

/** En pantallas pequeñas el panel tapa todo: seguir un enlace lo cierra. */
const closeOnSmallScreen = (close: () => void) => () => {
  if (window.matchMedia?.('(max-width: 900px)').matches) close()
}

type ChooseProps = { disabled: boolean; onChoose: (suggestion: Suggestion) => void }

function Suggestions({ items, disabled, onChoose }: ChooseProps & { items: readonly Suggestion[] }) {
  return (
    <ul className={styles.suggestions}>
      {items.map((s) => (
        <li key={s.label}><button type="button" disabled={disabled} onClick={() => onChoose(s)}>{s.label}</button></li>
      ))}
    </ul>
  )
}

function Topics({ topics, ...choose }: ChooseProps & { topics: readonly Topic[] }) {
  return (
    <div className={styles.topics}>
      <p>Con tu rol puedes preguntar sobre:</p>
      {topics.map((topic) => (
        <section key={topic.id} aria-label={topic.name}>
          <h3>{topic.name}</h3>
          <Suggestions items={topic.suggestions} {...choose} />
        </section>
      ))}
    </div>
  )
}

type MessageProps = {
  exchange: Exchange
  busy: boolean
  onChoose: (suggestion: Suggestion) => void
  onNavigate: () => void
  onRetry: () => void
}

function Message({ exchange: { question, answer, error }, busy, onChoose, onNavigate, onRetry }: MessageProps) {
  return (
    <>
      <p className={styles.question}><span className="visually-hidden">Tú: </span>{question}</p>
      {!answer && !error && <p className={styles.pending}><Spinner decorative /> Consultando…</p>}
      {error && (
        <Alert variant="error">{error} <Button variant="link" disabled={busy} onClick={onRetry}>Reintentar</Button></Alert>
      )}
      {answer && (
        <div className={styles.answer} data-outcome={answer.outcome}>
          <span className="visually-hidden">Asistente: </span>
          <p>{answer.answer}</p>
          {answer.links.length > 0 && (
            <ul className={styles.links}>
              {answer.links.map((l) => <li key={l.path}><Link to={l.path} onClick={onNavigate}>{l.label}</Link></li>)}
            </ul>
          )}
          {answer.suggestions.length > 0 && (
            <>
              <p className={styles.hint}>Puedes preguntarme:</p>
              <Suggestions items={answer.suggestions} disabled={busy} onChoose={onChoose} />
            </>
          )}
        </div>
      )}
    </>
  )
}
