import { useEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { api } from './api'
import Assistant from './assistant'
import { money } from './assistant-data'
import ProductComparison from './product-comparison'
import './styles.css'

const categories = ['Audio', 'Creative', 'Desk', 'Kitchen', 'Travel']

function clearReviewLink() {
  const url = new URL(window.location.href)
  if (!url.searchParams.has('proposal')) return
  url.searchParams.delete('proposal')
  if (url.hash === '#checkout-review') url.hash = ''
  window.history.replaceState(null, '', url)
}

function App() {
  const [csrf, setCsrf] = useState('')
  const [catalog, setCatalog] = useState(null)
  const [cart, setCart] = useState(null)
  const [filters, setFilters] = useState(new URLSearchParams())
  const [recommended, setRecommended] = useState(false)
  const [page, setPage] = useState(0)
  const [selected, setSelected] = useState([])
  const [comparison, setComparison] = useState(null)
  const [proposal, setProposal] = useState(null)
  const [receipt, setReceipt] = useState(null)
  const [budget, setBudget] = useState('')
  const [notice, setNotice] = useState('')
  const [catalogError, setCatalogError] = useState('')
  const [catalogLoading, setCatalogLoading] = useState(true)
  const [commerceBusy, setBusy] = useState(false)
  const [assistantBusy, setAssistantBusy] = useState(false)
  const busy = commerceBusy || assistantBusy
  const focusReview = useRef(false)

  useEffect(() => {
    let current = true
    async function start() {
      try {
        const session = await api('/session')
        const initialCart = await api('/cart')
        if (current) {
          setCsrf(session.csrfToken)
          setCart(initialCart)
          setBudget(initialCart.budget ?? '')
        }
        const proposalId = new URLSearchParams(window.location.search).get('proposal')
        if (proposalId && /^[1-9][0-9]{0,18}$/.test(proposalId)) {
          const savedProposal = await api('/checkout/proposals/' + proposalId)
          if (current && savedProposal.status === 'PENDING') {
            setProposal(savedProposal)
          } else if (current) {
            setNotice('This proposal is ' + savedProposal.status.toLowerCase() + '.')
          }
        }
      } catch (error) {
        if (current) setNotice(error.message)
      }
    }
    start()
    return () => { current = false }
  }, [])

  useEffect(() => {
    let current = true
    const params = new URLSearchParams(filters)
    if (recommended) params.set('limit', '12')
    else params.set('page', page)
    setCatalogLoading(true)
    setCatalogError('')
    api('/products' + (recommended ? '/recommendations' : '') + '?' + params)
      .then(data => {
        if (current) setCatalog(recommended ? { items: data, totalPages: 1 } : data)
      })
      .catch(error => {
        if (current) setCatalogError(error.message)
      })
      .finally(() => {
        if (current) setCatalogLoading(false)
      })
    return () => { current = false }
  }, [filters, page, recommended])

  useEffect(() => {
    if (proposal && (focusReview.current || window.location.hash === '#checkout-review')) {
      focusReview.current = false
      document.getElementById('checkout-review')?.focus()
    }
  }, [proposal])

  function search(event) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const params = new URLSearchParams([...form].filter(([, value]) => value !== ''))
    setRecommended(event.nativeEvent.submitter?.value === 'recommend')
    setFilters(params)
    setPage(0)
  }

  async function action(run) {
    setBusy(true)
    setNotice('')
    try {
      await run()
    } catch (error) {
      setNotice(error.message)
    } finally {
      setBusy(false)
    }
  }

  function updateCart(path, method, body) {
    return action(async () => {
      setCart(await api('/cart' + path, { method, body, csrf }))
      setProposal(null)
      clearReviewLink()
    })
  }

  function review() {
    return action(async () => {
      setReceipt(null)
      clearReviewLink()
      setProposal(await api('/checkout/proposals', { method: 'POST', csrf }))
    })
  }

  async function synchronizeCommerce(turn, write) {
    if (turn?.cart) setCart(turn.cart)
    if (!write) return
    setProposal(null)
    clearReviewLink()
    if (turn?.checkoutProposal) setReceipt(null)
    try {
      const updated = await api('/cart')
      setCart(updated)
      setBudget(updated.budget ?? '')
    } catch {
      setNotice('Could not refresh the cart. Reload to check its current state.')
    }
  }

  function openAssistantReview(id) {
    return action(async () => {
      const saved = await api('/checkout/proposals/' + id)
      if (saved.status !== 'PENDING') throw new Error('This proposal is ' + saved.status.toLowerCase() + '.')
      setReceipt(null)
      focusReview.current = true
      setProposal(saved)
    })
  }

  function resolve(approved) {
    return action(async () => {
      const data = await api('/checkout/proposals/' + proposal.id + (approved ? '/approve' : '/reject'), {
        method: 'POST', body: approved ? { approved: true } : undefined, csrf,
      })
      setProposal(null)
      clearReviewLink()
      if (approved) {
        setReceipt(data)
        setCart(await api('/cart'))
        setFilters(previous => new URLSearchParams(previous))
      }
    })
  }

  function toggleCompare(id) {
    setSelected(previous => previous.includes(id) ? previous.filter(item => item !== id) : [...previous, id])
    setComparison(null)
  }

  const quantityInCart = id => cart?.items.find(item => item.productId === id)?.quantity ?? 0

  return (
    <>
      <a className="skip-link" href="#main">Skip to content</a>
      <header className="topbar">
        <div className="shell nav-row">
          <a className="brand" href="#main"><span className="brand-mark" aria-hidden="true">✦</span>AgentCart <span>AI</span></a>
          <nav aria-label="Main navigation"><a href="#assistant">Assistant</a><a href="#catalog">Catalog</a><a href="#cart">Cart{cart?.items.length ? ' (' + cart.items.length + ')' : ''}</a></nav>
        </div>
      </header>
      <main className="shell" id="main">
        <div className="workspace-intro">
          <div><h1>Shopping workspace</h1><p>Discover products, compare your options and shop within your budget.</p></div>
          <a className="browse-link" href="#catalog">Browse catalog <span aria-hidden="true">›</span></a>
        </div>
        <Assistant csrf={csrf} commerceBusy={commerceBusy} onBusy={setAssistantBusy}
          onCommerce={synchronizeCommerce} onReview={openAssistantReview} />
        <div className="commerce-grid">
        <section className="panel catalog-panel" aria-labelledby="catalog">
          <div className="section-heading"><h2 id="catalog">Product catalog</h2>
            {catalog?.totalElements !== undefined && <span>{catalog.totalElements} products</span>}
          </div>
          <form onSubmit={search} className="catalog-filters my-4 flex flex-wrap items-end gap-3">
            <label>Search<input name="q" type="search" maxLength="120" /></label>
            <label>Category<select name="category"><option value="">All categories</option>
              {categories.map(category => <option key={category}>{category}</option>)}
            </select></label>
            <label>Max price<input name="maxPrice" type="number" min="0" step=".01" /></label>
            <label className="inline-flex items-center gap-2 pb-2">
              <input name="inStock" type="checkbox" value="true" />In stock
            </label>
            <button type="submit">Search</button>
            <button className="secondary" type="submit" value="recommend">Recommend</button>
          </form>
          <div className="mb-4 flex items-center gap-3">
            <button className="secondary" disabled={selected.length < 2 || busy}
              onClick={() => action(async () => setComparison(await api('/products/compare?ids=' + selected.join(','))))}>
              Compare ({selected.length}/4)
            </button>
            {comparison && <button className="secondary" onClick={() => setComparison(null)}>Close comparison</button>}
          </div>
          {comparison && <ProductComparison comparison={comparison} />}
          {catalogLoading && <p role="status">Loading catalog…</p>}
          {catalogError && <p role="alert">{catalogError}</p>}
          {!catalogLoading && !catalogError && catalog && <>
            {recommended && <h3 className="mb-3 font-semibold">Recommended products</h3>}
            {!catalog.items.length && <p>No products match your filters.</p>}
            <ul className="product-grid">
              {catalog.items.map(product => <li key={product.id} className="product-card">
                <p className="category-label">{product.category}</p>
                <h3 className="font-semibold">{product.name}</h3>
                <p className="grow text-sm text-stone-600">{product.description}</p>
                <p className="product-meta"><strong>{money(product.unitPrice, product.currency)}</strong><span>{product.stockQuantity} in stock</span></p>
                <div className="flex flex-wrap items-center gap-3">
                  <button disabled={!csrf || busy || quantityInCart(product.id) >= product.stockQuantity}
                    onClick={() => updateCart('/items/' + product.id, 'PUT', { quantity: quantityInCart(product.id) + 1 })}>
                    Add to cart
                  </button>
                  <label className="inline-flex items-center gap-2">
                    <input type="checkbox" checked={selected.includes(product.id)}
                      disabled={selected.length >= 4 && !selected.includes(product.id)}
                      onChange={() => toggleCompare(product.id)} />
                    Compare<span className="sr-only"> {product.name}</span>
                  </label>
                </div>
              </li>)}
            </ul>
            {catalog.totalPages > 1 && <nav aria-label="Catalog pages" className="mt-4 flex items-center gap-3">
              <button className="secondary" disabled={!page} onClick={() => setPage(page - 1)}>Previous</button>
              <span>Page {page + 1} of {catalog.totalPages}</span>
              <button className="secondary" disabled={page + 1 >= catalog.totalPages} onClick={() => setPage(page + 1)}>Next</button>
            </nav>}
          </>}
        </section>
        <aside aria-labelledby="cart" className="panel cart-panel">
          <div className="section-heading"><h2 id="cart">Shopping cart</h2><span>Budget tracker</span></div>
          {notice && <p role="alert" className="my-3 rounded bg-red-50 p-2 text-red-900">{notice}</p>}
          {cart && <>
            {cart.items.length === 0 && <p className="my-3">Your cart is empty.</p>}
            <ul className="my-3 divide-y divide-stone-200">
              {cart.items.map(item => <li key={item.productId} className="space-y-1 py-2">
                <p className="font-medium">{item.name}</p>
                <p className="text-sm">{item.quantity} × {money(item.unitPrice, cart.currency)}</p>
                <div className="flex gap-2">
                  {item.quantity > 1 && <button className="secondary" disabled={busy}
                    aria-label={'Decrease quantity for ' + item.name}
                    onClick={() => updateCart('/items/' + item.productId, 'PUT', { quantity: item.quantity - 1 })}>−</button>}
                  <button className="secondary" disabled={busy} aria-label={'Remove ' + item.name}
                    onClick={() => updateCart('/items/' + item.productId, 'DELETE')}>Remove</button>
                </div>
              </li>)}
            </ul>
            <form className="flex flex-wrap items-end gap-2" onSubmit={event => {
              event.preventDefault()
              updateCart('/budget', 'PUT', { amount: budget === '' ? null : budget })
            }}>
              <label>Budget ({cart.currency})<input type="number" min=".01" step=".01" value={budget}
                onChange={event => setBudget(event.target.value)} /></label>
              <button className="secondary" type="submit" disabled={busy}>Save</button>
            </form>
            <div className="cart-totals">
              <p><span>Cart total</span><strong>{money(cart.total, cart.currency)}</strong></p>
              <p><span>Budget</span><strong>{cart.budget ? money(cart.budget, cart.currency) : 'No limit set'}</strong></p>
              {cart.budget && <progress aria-label="Budget used" value={Math.min(Number(cart.total), Number(cart.budget))} max={cart.budget} />}
            </div>
            {cart.issues.filter(issue => issue.code !== 'EMPTY_CART').map(issue =>
              <p key={issue.code + issue.productId} className="text-sm text-red-900">{issue.detail}</p>)}
            <button disabled={busy || !cart.eligible} onClick={review}>Review checkout</button>
          </>}
          {proposal && <section id="checkout-review" tabIndex={-1} aria-labelledby="review" className="mt-4 rounded-lg bg-emerald-50 p-3">
            <h3 id="review" className="font-semibold">Review simulated checkout</h3>
            <p className="text-sm">Proposal #{proposal.id}</p>
            <ul className="my-2 text-sm">{proposal.items.map(item =>
              <li key={item.productId}>{item.quantity} × {item.name} at {money(item.unitPrice, proposal.currency)}</li>)}</ul>
            <p>Total {money(proposal.total, proposal.currency)}</p>
            {proposal.budget && <p>Budget {money(proposal.budget, proposal.currency)}</p>}
            <div className="mt-3 flex flex-wrap gap-2">
              <button disabled={busy} onClick={() => resolve(true)}>Approve order</button>
              <button disabled={busy} className="secondary" onClick={() => resolve(false)}>Reject</button>
            </div>
          </section>}
          {receipt && <section className="mt-4 rounded-lg bg-emerald-50 p-3" aria-label="Simulated order receipt">
            <p role="status" className="font-semibold">Simulated order #{receipt.id} approved · {money(receipt.total, receipt.currency)}</p>
            <ul className="mt-2 text-sm">{receipt.items.map(item =>
              <li key={item.productId}>{item.quantity} × {item.name}</li>)}</ul>
          </section>}
        </aside>
        </div>
      </main>
    </>
  )
}

createRoot(document.getElementById('root')).render(<App />)
