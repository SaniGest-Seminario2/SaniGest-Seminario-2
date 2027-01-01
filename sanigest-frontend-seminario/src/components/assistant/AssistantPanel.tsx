import { faArrowUp, faCircleQuestion, faRotateLeft, faXmark } from '@fortawesome/free-solid-svg-icons'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'
import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { Link } from 'react-router'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Alert, Button, Spinner } from '@/components/ui'
import { useGetAssistantCapabilitiesQuery } from '@/apis/assistant/assistantApi'
import { MAX_QUESTION, type Exchange, type Suggestion, type Topic } from '@/types/assistant'
import styles from './Assistant.module.css'

const t = translator('assistant')
const common = translator('common')

type PanelProps = {
  id: string
  companyId: number
  exchanges: readonly Exchange[]
  busy: boolean
  /** `retryId` repeats a failed question in its place. */
  onAsk: (question: string, retryId?: number) => void
  onClear: () => void
  onClose: () => void
}

/** Non-modal side panel: the screen can still be used while asking. */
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
  // With braces: in recent browsers scrollIntoView returns a promise, which React would take for the cleanup.
  useEffect(() => { endRef.current?.scrollIntoView?.({ block: 'end' }) }, [exchanges])

  function submit(question: string) {
    if (!question.trim() || busy || !available) return
    setShowTopics(false)
    setDraft('')
    onAsk(question)
  }

  /** An incomplete suggestion is left typed, with the cursor at the end, so that the user adds the missing data. */
  function chooseSuggestion({ prompt, complete }: Suggestion) {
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
        <h2 id={titleId}>{t('title')}</h2>
        <button type="button" className={styles.iconButton} aria-pressed={showTopics} onClick={() => setShowTopics((previous) => !previous)}>
          <FontAwesomeIcon icon={faCircleQuestion} aria-hidden="true" /> {t('whatToAsk')}
        </button>
        {!empty && (
          <button type="button" className={styles.iconButton} aria-label={t('newConversation')} title={t('newConversation')}
            disabled={busy} onClick={onClear}>
            <FontAwesomeIcon icon={faRotateLeft} aria-hidden="true" />
          </button>
        )}
        <button type="button" className={styles.iconButton} aria-label={t('close')} onClick={onClose}>
          <FontAwesomeIcon icon={faXmark} aria-hidden="true" />
        </button>
      </header>

      <div className={styles.body}>
        {isLoading && <Spinner />}
        {error && !data && (
          <Alert variant="error">
            {getErrorMessage(error)} <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
          </Alert>
        )}
        {data && !available && <Alert>{t('unavailable')}</Alert>}
        {data && (showTopics
          ? <TopicList topics={data.topics} disabled={busy || !available} onChoose={chooseSuggestion} />
          : empty && (
            <div className={styles.welcome}>
              <p>{t('welcome')}</p>
              <SuggestionList items={data.starters} disabled={busy || !available} onChoose={chooseSuggestion} />
            </div>
          ))}
        <div role="log" aria-label={t('conversation')} hidden={showTopics || empty}>
          {exchanges.map((exchange) => (
            <ExchangeMessage key={exchange.id} exchange={exchange} busy={busy} onChoose={chooseSuggestion} onNavigate={closeOnSmallScreen(onClose)}
              onRetry={() => onAsk(exchange.question, exchange.id)} />
          ))}
          <div ref={endRef} />
        </div>
      </div>

      <form className={styles.composer} onSubmit={(event) => { event.preventDefault(); submit(draft) }}>
        <textarea ref={inputRef} rows={2} value={draft} maxLength={MAX_QUESTION} aria-label={t('yourQuestion')}
          placeholder={t('typeQuestion')} onChange={(event) => setDraft(event.target.value)} onKeyDown={onInputKeyDown} />
        <button type="submit" className={styles.send} aria-label={t('send')} disabled={busy || !available || !draft.trim()}>
          <FontAwesomeIcon icon={faArrowUp} aria-hidden="true" />
        </button>
        <small>
          {t('warning')}
        </small>
      </form>
    </section>
  )
}

/** On small screens the panel covers everything: following a link closes it. */
const closeOnSmallScreen = (close: () => void) => () => {
  if (window.matchMedia?.('(max-width: 900px)').matches) close()
}

type ChooseProps = { disabled: boolean; onChoose: (suggestion: Suggestion) => void }

function SuggestionList({ items, disabled, onChoose }: ChooseProps & { items: readonly Suggestion[] }) {
  return (
    <ul className={styles.suggestions}>
      {items.map((text) => (
        <li key={text.label}><button type="button" disabled={disabled} onClick={() => onChoose(text)}>{text.label}</button></li>
      ))}
    </ul>
  )
}

function TopicList({ topics, ...choose }: ChooseProps & { topics: readonly Topic[] }) {
  return (
    <div className={styles.topics}>
      <p>{t('topics')}</p>
      {topics.map((topic) => (
        <section key={topic.id} aria-label={topic.name}>
          <h3>{topic.name}</h3>
          <SuggestionList items={topic.suggestions} {...choose} />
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

function ExchangeMessage({ exchange: { question, answer, error }, busy, onChoose, onNavigate, onRetry }: MessageProps) {
  return (
    <>
      <p className={styles.question}><span className="visually-hidden">{t('you')} </span>{question}</p>
      {!answer && !error && <p className={styles.pending}><Spinner decorative /> {t('thinking')}</p>}
      {error && (
        <Alert variant="error">{error} <Button variant="link" disabled={busy} onClick={onRetry}>{common('retry')}</Button></Alert>
      )}
      {answer && (
        <div className={styles.answer} data-outcome={answer.outcome}>
          <span className="visually-hidden">{t('answerFrom')} </span>
          <p>{answer.answer}</p>
          {answer.links.length > 0 && (
            <ul className={styles.links}>
              {answer.links.map((link) => <li key={link.path}><Link to={link.path} onClick={onNavigate}>{link.label}</Link></li>)}
            </ul>
          )}
          {answer.suggestions.length > 0 && (
            <>
              <p className={styles.hint}>{t('youCanAsk')}</p>
              <SuggestionList items={answer.suggestions} disabled={busy} onChoose={onChoose} />
            </>
          )}
        </div>
      )}
    </>
  )
}
