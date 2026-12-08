import assert from 'node:assert/strict'
import { test } from 'node:test'
import { ApiError, api } from '../src/api.js'
import { comparisonsFrom, describeAction, toolSummary } from '../src/assistant-data.js'

test('describes the exact product and quantity, and refuses to describe checkout approval as an agent grant', () => {
  assert.equal(describeAction({ tool: 'addToCart', arguments: { productId: 9, quantity: 3 } }, 'Travel Mug'),
    'Add 3 × Travel Mug (product #9) to the cart.')
  assert.equal(describeAction({ tool: 'approveCheckout', arguments: {} }), null)
})

test('distinguishes clearing a budget from setting it', () => {
  assert.equal(describeAction({ tool: 'updateBudget', arguments: { amount: null } }), 'Clear the cart budget.')
  assert.match(describeAction({ tool: 'updateBudget', arguments: { amount: '42.00' } }), /42/)
})

test('summarizes typed tool results and rejected calls without serializing raw data', () => {
  assert.equal(toolSummary({ tool: 'checkInventory', result: { productId: 4, stockQuantity: 0 } }), 'Product #4 · 0 in stock')
  assert.equal(toolSummary({ code: 'ACTION_NOT_AUTHORIZED', result: { private: 'hidden' } }), 'Awaiting your confirmation')
  assert.equal(toolSummary({ tool: 'getRecommendations', result: [{ name: 'Fixture' }] }), '1 products returned')
})

test('renders a comparison only from a successful comparison tool', () => {
  const result = { products: [{ id: 1 }, { id: 2 }], specKeys: [] }
  const tool = { tool: 'compareProducts', result }
  assert.deepEqual(comparisonsFrom({ tools: [{ ...tool, status: 'REJECTED' }, { ...tool, status: 'SUCCEEDED' }] }), [result])
})

test('keeps partial effects from a failed HTTP response and sends CSRF on a confirmed turn', async t => {
  const payload = { errorCode: 'TIMEOUT', cart: { total: '25.00' } }
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json(payload, { status: 504 }))
  const body = { message: 'Confirm', actions: [{ tool: 'prepareCheckout', arguments: {} }] }
  await assert.rejects(api('/agent/messages', { method: 'POST', csrf: 'fixture-token', body }), error =>
    error instanceof ApiError && error.status === 504 && error.data.cart.total === '25.00')
  assert.equal(fetch.mock.calls[0].arguments[1].headers['X-CSRF-Token'], 'fixture-token')
  assert.deepEqual(JSON.parse(fetch.mock.calls[0].arguments[1].body), body)
})
