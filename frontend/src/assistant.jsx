import { useEffect, useRef, useState } from 'react'
import { api } from './api'
import { comparisonsFrom, describeAction, money, toolSummary } from './assistant-data'
import ProductComparison from './product-comparison'

const prompts = [
  'Find audio products under $50',
  'Compare two travel essentials',
  'Check my cart and budget',
]

function Activity({ turn }) {
  const tools = turn?.tools ?? []
  const completed = tools.filter(tool => tool.status === 'SUCCEEDED').length
  return <aside className="activity panel" aria-labelledby="activity-title">
    <div className="panel-heading">
      <div className="icon-tile" aria-hidden="true">≡</div>
      <div><h2 id="activity-title">Agent activity</h2><p>Tools from the selected reply</p></div>
    </div>
    <div className="activity-body">
      {!turn && <div className="activity-empty"><span aria-hidden="true">···</span><p>Tool calls will appear here after a reply.</p></div>}
      {turn && <>
        <p className="activity-count">{tools.length} tool {tools.length === 1 ? 'call' : 'calls'} · {completed} succeeded</p>
        {turn.provider === 'mock' && <p className="test-label">Deterministic test fixture</p>}
        {tools.length > 0 && <ol className="tool-list">{tools.map(tool => (
          <li key={tool.evidence}>
            <span className="sequence">{tool.evidence}</span>
            <div><code>{tool.tool}</code><p>{toolSummary(tool)}</p></div>
            <span className={tool.status === 'SUCCEEDED' ? 'tool-ok' : 'tool-failed'}>
              {tool.status === 'SUCCEEDED' ? 'Success' : 'Rejected'}
            </span>
          </li>
        ))}</ol>}
      </>}
    </div>
  </aside>
}

function ConfirmAction({ action, known, disabled, onConfirm, onDismiss }) {
  const id = action.arguments.productId
  const [resolved, setResolved] = useState(null)
  const knownProduct = id && known.find(product => product.id === id)
  useEffect(() => {
    if (!id || knownProduct) return
    const controller = new AbortController()
    api('/products/' + id, { signal: controller.signal })
      .then(product => setResolved({ id, name: product.name }))
      .catch(error => {
        if (!controller.signal.aborted) setResolved({ id, error: error.message })
      })
    return () => controller.abort()
  }, [id, knownProduct])
  const name = knownProduct?.name ?? (resolved?.id === id ? resolved?.name : null)
  const description = describeAction(action, name ?? 'this item')
  if (!description) return null
  return <section className="confirm-card" aria-label="Action confirmation">
    <p className="confirm-title">Confirm this action</p>
    <p>{description}</p>
    {id && !name && <p role="status">{resolved?.error ?? 'Checking the catalog item…'}</p>}
    <div className="inline-actions">
      <button type="button" disabled={disabled || Boolean(id && !name)} onClick={() => onConfirm(description)}>Confirm action</button>
      <button type="button" className="secondary" disabled={disabled} onClick={onDismiss}>Dismiss</button>
    </div>
  </section>
}

export default function Assistant({ csrf, commerceBusy, onBusy, onCommerce, onReview }) {
  const [messages, setMessages] = useState([])
  const [draft, setDraft] = useState('')
  const [availability, setAvailability] = useState(null)
  const [activeTurn, setActiveTurn] = useState(null)
  const [pending, setPending] = useState([])
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const [retry, setRetry] = useState(null)
  const [loadAttempt, setLoadAttempt] = useState(0)
  const [initialized, setInitialized] = useState(false)
  const lock = useRef(false)
  const composer = useRef(null)
  const lastMessage = useRef(null)
  const appending = useRef(false)

  useEffect(() => {
    if (!csrf) return
    const controller = new AbortController()
    const { signal } = controller
    Promise.all([api('/agent/status', { signal }), api('/agent/history', { signal })])
      .then(([status, history]) => {
        if (signal.aborted) return
        setAvailability(status)
        setMessages(history.messages)
        setInitialized(true)
        setError('')
      })
      .catch(() => { if (!signal.aborted) setError('Could not load the assistant. Try reconnecting.') })
    return () => controller.abort()
  }, [csrf, loadAttempt])

  useEffect(() => {
    if (appending.current) lastMessage.current?.scrollIntoView({ block: 'nearest' })
  }, [messages, busy])

  const disabled = !initialized || !availability?.configured || Boolean(busy) || commerceBusy
  function begin(label) {
    if (lock.current || commerceBusy) return false
    lock.current = true
    setBusy(label)
    onBusy(true)
    setError('')
    setRetry(null)
    return true
  }
  function finish() {
    lock.current = false
    setBusy('')
    onBusy(false)
  }

  function record(turn, confirmed) {
    if (!turn?.assistant) return
    setMessages(current => [...current, { ...turn.assistant, turn }])
    setActiveTurn(turn)
    if (!confirmed) setPending(turn.proposedActions ?? [])
    if (turn.errorCode === 'UNCONFIGURED') setAvailability({ provider: 'groq', configured: false })
  }

  async function send(text, action) {
    const message = text.trim()
    if (disabled || !message || !begin('Working…')) return
    setPending(current => action ? current.filter(item => item !== action) : [])
    setDraft('')
    appending.current = true
    setMessages(current => [...current, { role: 'user', content: message }])
    try {
      const turn = await api('/agent/messages', {
        method: 'POST', csrf, body: action ? { message, actions: [action] } : { message },
      })
      record(turn, Boolean(action))
      if (turn.cart || action) await onCommerce(turn, Boolean(action))
    } catch (failure) {
      const turn = failure.data?.assistant ? failure.data : null
      record(turn, Boolean(action))
      if (action || turn?.cart) await onCommerce(turn, Boolean(action))
      if (turn?.errorCode !== 'UNCONFIGURED') {
        setError(action
          ? 'The confirmed request did not finish normally. Check your cart and activity before sending another request.'
          : turn?.assistant ? 'The assistant did not finish. You can retry this message.' : 'Could not send your message. Try again.')
        if (!action) setRetry(message)
      }
    } finally {
      finish()
    }
  }

  async function reset() {
    if (!initialized || !begin('Resetting…')) return
    try {
      const history = await api('/agent/history', { method: 'DELETE', csrf })
      appending.current = false
      setMessages(history.messages)
      setPending([])
      setActiveTurn(null)
      setDraft('')
    } catch {
      setError('Could not reset the conversation. Try again.')
    } finally {
      finish()
    }
  }

  const products = messages.flatMap(message => message.turn?.products ?? []).reverse()
  return <section id="assistant" className="assistant-grid" aria-label="Shopping assistant workspace">
    <section className="panel assistant" aria-labelledby="assistant-title">
      <div className="panel-heading assistant-heading">
        <div className="icon-tile" aria-hidden="true">✦</div>
        <div><h2 id="assistant-title">Shopping assistant</h2><p>Product discovery, comparisons and cart help</p></div>
        <button type="button" className="secondary reset-button" disabled={!initialized || Boolean(busy) || commerceBusy} onClick={reset}>Reset chat</button>
      </div>
      {availability?.provider === 'mock' && <p className="config-note test-label">Test mode · deterministic responses</p>}
      {availability?.configured === false && <div className="config-note" role="status">
        <strong>Assistant setup required</strong>
        <p>Set <code>GROQ_API_KEY</code> on the backend and restart it, then reload this page to enable chat. The catalog and cart are ready to use.</p>
      </div>}
      <div className="conversation" role="log" aria-label="Conversation" aria-live="polite">
        {messages.length === 0 && <div className="chat-welcome">
          <div className="welcome-mark" aria-hidden="true">✦</div>
          <h3>What are you shopping for?</h3>
          <p>Find something within your budget, compare options or check what’s in stock.</p>
          <div className="prompt-row">{prompts.map(prompt => <button type="button" key={prompt} className="prompt"
            disabled={disabled} onClick={() => { setDraft(prompt); composer.current?.focus() }}>{prompt}</button>)}</div>
        </div>}
        {messages.map((message, index) => <article key={index} className={'chat-message ' + message.role}>
          <h3>{message.role === 'user' ? 'You' : 'Assistant'}</h3>
          <p className="message-text">{message.content}</p>
          {message.turn?.provider === 'mock' && <p className="test-label">Test response</p>}
          {message.turn?.products?.length > 0 && <ul className="result-products" aria-label="Assistant product results">
            {message.turn.products.map(product => <li key={product.id}>
              <span>{product.category}</span><strong>{product.name}</strong>
              <p>{money(product.unitPrice, product.currency)} · {product.stockQuantity} in stock</p>
              <button type="button" className="secondary" disabled={disabled || product.stockQuantity < 1}
                onClick={() => setPending([{ tool: 'addToCart', arguments: { productId: product.id, quantity: 1 } }])}>Add through assistant</button>
            </li>)}
          </ul>}
          {comparisonsFrom(message.turn).map((comparison, i) => <ProductComparison key={i} comparison={comparison} />)}
          {message.turn?.checkoutProposal && <button type="button" className="secondary"
            disabled={Boolean(busy) || commerceBusy} onClick={() => onReview(message.turn.checkoutProposal.id)}>Open checkout review</button>}
          {message.turn && <button type="button" className="text-button" aria-pressed={activeTurn === message.turn}
            onClick={() => setActiveTurn(message.turn)}>View {message.turn.tools.length} {message.turn.tools.length === 1 ? 'tool call' : 'tool calls'}</button>}
        </article>)}
        <div ref={lastMessage} />
      </div>
      <div className="compose-area">
        {pending.map((action, i) => <ConfirmAction key={action.tool + JSON.stringify(action.arguments)} action={action} known={products}
          disabled={disabled} onConfirm={description => send('Please apply this confirmed action: ' + description, action)}
          onDismiss={() => setPending(current => current.filter((_, index) => index !== i))} />)}
        {error && <div className="assistant-error" role="alert">{error}{' '}
          {retry && <button type="button" className="secondary" disabled={disabled} onClick={() => send(retry)}>Retry message</button>}
          {!initialized && <button type="button" className="secondary" onClick={() => setLoadAttempt(value => value + 1)}>Reconnect</button>}
        </div>}
        <form className="composer" onSubmit={event => { event.preventDefault(); send(draft) }}>
          <label className="sr-only" htmlFor="shopping-message">Shopping message</label>
          <textarea id="shopping-message" ref={composer} value={draft} onChange={event => setDraft(event.target.value)}
            rows={2} maxLength={2000} disabled={disabled} placeholder="Ask about products, prices or your cart…" />
          <button type="submit" disabled={disabled || !draft.trim()}>Send <span aria-hidden="true">↑</span></button>
        </form>
        <p className="compose-hint" role="status">{busy || (!initialized && !error ? 'Connecting…' : 'Cart changes and checkout preparation require confirmation.')}</p>
      </div>
    </section>
    <Activity turn={activeTurn} />
  </section>
}
