import assert from 'node:assert/strict'
import { after, before, test } from 'node:test'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'
import { chromium } from 'playwright-core'

const baseURL = process.env.AGENTCART_E2E_URL ?? 'http://127.0.0.1:3000'
const screenshots = process.env.AGENTCART_SCREENSHOTS
const desktop = { width: 1440, height: 1000 }
const mobile = { width: 390, height: 844 }
let browser

before(async () => {
  browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH,
    args: process.env.CHROMIUM_NO_SANDBOX === '1' ? ['--no-sandbox'] : [],
  })
  if (screenshots) await mkdir(screenshots, { recursive: true })
})
after(async () => browser?.close())

async function capture(page, name) {
  if (screenshots) await page.screenshot({ path: join(screenshots, name + '.png') })
}

async function json(response) {
  assert.ok(response.ok(), `HTTP ${response.status()} for ${response.url()}`)
  return response.json()
}

async function submit(page, text) {
  await page.getByRole('textbox', { name: 'Shopping message' }).fill(text)
  await page.getByRole('button', { name: 'Send', exact: false }).click()
}

test('real unconfigured backend keeps commerce available and isolates stored chat by session', async () => {
  const context = await browser.newContext({ baseURL, viewport: desktop })
  const outsider = await browser.newContext({ baseURL })
  try {
    const page = await context.newPage()
    page.setDefaultTimeout(8000)
    await page.goto('/')
    await page.getByText('Assistant setup required').waitFor()
    assert.equal(await page.getByRole('textbox', { name: 'Shopping message' }).isDisabled(), true)
    const tile = page.getByRole('listitem').filter({ has: page.getByRole('heading', { name: 'Amber Whisk Set' }) })
    await tile.waitFor()
    await capture(page, 'phase4-desktop')

    const { csrfToken } = await json(await context.request.get('/api/session'))
    const headers = { 'X-CSRF-Token': csrfToken }
    const unavailable = await context.request.post('/api/agent/messages', { headers, data: { message: 'Private shopper message' } })
    assert.equal(unavailable.status(), 503)
    assert.equal((await unavailable.json()).errorCode, 'UNCONFIGURED')
    await outsider.request.get('/api/session')
    assert.deepEqual((await json(await outsider.request.get('/api/agent/history'))).messages, [])
    await page.reload()
    await page.getByText('Private shopper message').waitFor()
    await page.getByRole('button', { name: 'Reset chat' }).click()
    await page.getByRole('heading', { name: 'What are you shopping for?' }).waitFor()
    assert.deepEqual((await json(await context.request.get('/api/agent/history'))).messages, [])

    await page.getByLabel('Budget (USD)').fill('50')
    await page.getByRole('button', { name: 'Save', exact: true }).click()
    await tile.getByRole('button', { name: 'Add to cart' }).click()
    await page.getByRole('complementary', { name: 'Shopping cart' }).getByText('Amber Whisk Set').waitFor()
    const cart = await json(await context.request.get('/api/cart'))
    assert.equal(cart.budget, '50.00')
    assert.equal(cart.items[0].name, 'Amber Whisk Set')
  } finally {
    await context.close()
    await outsider.close()
  }
})

test('mobile viewport has no document overflow and the catalog remains navigable', async () => {
  const page = await browser.newPage({ baseURL, viewport: mobile, isMobile: true, hasTouch: true })
  try {
    await page.goto('/')
    await page.getByText('Assistant setup required').waitFor()
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
    await capture(page, 'phase4-mobile')
    await page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Catalog' }).click()
    await page.getByRole('heading', { name: 'Product catalog' }).waitFor()
  } finally {
    await page.close()
  }
})

test('labeled deterministic conversation verifies results, retries, exact grants and the real checkout handoff', async () => {
  const context = await browser.newContext({ baseURL, viewport: desktop })
  try {
    const catalog = await json(await context.request.get('/api/products?category=Audio&inStock=true&maxPrice=50'))
    const [product, second] = catalog.items
    const comparison = await json(await context.request.get(`/api/products/compare?ids=${product.id},${second.id}`))
    const add = { tool: 'addToCart', arguments: { productId: product.id, quantity: 1 } }
    const prepare = { tool: 'prepareCheckout', arguments: {} }

    const grants = []
    const messages = []
    let failOnce = true
    const fulfill = (route, object, status = 200) => route.fulfill({ status, json: object })
    const actionCall = (evidence, action) => ({ evidence, tool: action.tool, status: 'REJECTED', code: 'ACTION_NOT_AUTHORIZED' })
    await context.route('**/api/agent/status', route => fulfill(route, { provider: 'mock', configured: true }))
    await context.route('**/api/agent/history', route => {
      if (route.request().method() === 'DELETE') messages.length = 0
      return fulfill(route, { messages, preferences: [] })
    })
    await context.route('**/api/agent/messages', async route => {
      const request = route.request()
      const body = request.postDataJSON()
      const csrf = request.headers()['x-csrf-token']
      assert.ok(csrf)
      if (body.message === 'Compare these two' && failOnce) {
        failOnce = false
        return fulfill(route, { detail: 'Fixture timeout' }, 504)
      }
      const turn = { provider: 'mock', state: 'COMPLETE', products: [], tools: [], proposedActions: [] }
      let response
      if (body.actions) {
        assert.equal(body.actions.length, 1)
        const [action] = body.actions
        grants.push(action)
        const headers = { 'X-CSRF-Token': csrf }
        if (action.tool === 'addToCart') {
          assert.deepEqual(action, add)
          turn.cart = await json(await context.request.put('/api/cart/items/' + product.id, {
            headers, data: { quantity: 1 },
          }))
          response = 'The requested item is in your cart.'
          turn.tools = [{ evidence: 1, tool: action.tool, status: 'SUCCEEDED', result: turn.cart }]
        } else {
          assert.deepEqual(action, prepare)
          turn.checkoutProposal = await json(await context.request.post('/api/checkout/proposals', { headers }))
          response = 'Your checkout proposal is ready to review.'
          turn.tools = [{ evidence: 1, tool: action.tool, status: 'SUCCEEDED', result: turn.checkoutProposal }]
        }
      } else if (body.message === 'Find audio products under $50') {
        response = 'Here are two options from the catalog.'
        turn.products = [product, second]
        turn.tools = [{ evidence: 1, tool: 'searchProducts', status: 'SUCCEEDED', result: { items: turn.products } }]
      } else if (body.message === 'Compare these two') {
        response = 'Here is the comparison.'
        turn.tools = [{ evidence: 1, tool: 'compareProducts', status: 'SUCCEEDED', result: comparison }]
      } else {
        assert.equal(body.message, 'Add the first option and prepare checkout')
        response = 'Confirm each action you want me to take.'
        turn.proposedActions = [add, prepare]
        turn.tools = [actionCall(1, add), actionCall(2, prepare)]
      }
      messages.push({ role: 'user', content: body.message }, { role: 'assistant', content: response })
      return fulfill(route, { ...turn, assistant: { role: 'assistant', content: response } })
    })

    const page = await context.newPage()
    page.setDefaultTimeout(8000)
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.goto('/')
    await page.getByText('Test mode · deterministic responses').waitFor()
    await page.getByRole('button', { name: 'Find audio products under $50' }).click()
    await page.getByRole('button', { name: 'Send' }).click()
    const result = page.getByRole('list', { name: 'Assistant product results' })
    await result.getByText(product.name).waitFor()
    await result.getByText(new RegExp(`${product.stockQuantity} in stock`)).first().waitFor()
    await page.getByText('1 tool call · 1 succeeded').waitFor()
    await capture(page, 'phase4-assistant-test')

    await submit(page, 'Compare these two')
    await page.getByRole('button', { name: 'Retry message' }).click()
    await page.getByRole('table', { name: 'Selected product comparison' }).waitFor()

    await submit(page, 'Add the first option and prepare checkout')
    const addCard = page.getByRole('region', { name: 'Action confirmation' }).filter({ hasText: product.name })
    await addCard.getByText(`Add 1 × ${product.name} (product #${product.id}) to the cart.`).waitFor()
    assert.deepEqual(grants, [])
    assert.deepEqual((await json(await context.request.get('/api/cart'))).items, [])
    await addCard.getByRole('button', { name: 'Confirm action' }).click()
    await page.getByRole('complementary', { name: 'Shopping cart' }).getByText(product.name).waitFor()
    assert.deepEqual(grants, [add])
    const prepareCard = page.getByRole('region', { name: 'Action confirmation' }).filter({ hasText: 'Create a checkout proposal' })
    await prepareCard.getByRole('button', { name: 'Confirm action' }).click()
    await page.getByRole('button', { name: 'Open checkout review' }).click()
    const review = page.getByRole('region', { name: 'Review simulated checkout' })
    await review.waitFor()
    assert.deepEqual(grants, [add, prepare])
    assert.equal(await page.getByRole('region', { name: 'Simulated order receipt' }).count(), 0)
    const stockBefore = (await json(await context.request.get('/api/products/' + product.id + '/inventory'))).stockQuantity
    await review.getByRole('button', { name: 'Approve order' }).click()
    await page.getByRole('region', { name: 'Simulated order receipt' }).getByText(product.name).waitFor()
    const stockAfter = (await json(await context.request.get('/api/products/' + product.id + '/inventory'))).stockQuantity
    assert.equal(stockAfter, stockBefore - 1)

    await page.reload()
    await page.getByText('Here is the comparison.').waitFor()
    await page.getByRole('button', { name: 'Reset chat' }).click()
    await page.getByRole('heading', { name: 'What are you shopping for?' }).waitFor()
    assert.deepEqual(errors, [])
  } finally {
    await context.close()
  }
})
