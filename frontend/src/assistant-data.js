export function money(amount, currency = 'USD') {
  return new Intl.NumberFormat(undefined, { style: 'currency', currency }).format(amount)
}

export function describeAction(action, productName) {
  const args = action.arguments
  switch (action.tool) {
    case 'addToCart': return `Add ${args.quantity} × ${productName} (product #${args.productId}) to the cart.`
    case 'removeFromCart': return `Remove the entire line for ${productName} (product #${args.productId}).`
    case 'updateBudget': return args.amount === null ? 'Clear the cart budget.' : `Set the cart budget to ${money(args.amount)} USD.`
    case 'prepareCheckout': return 'Create a checkout proposal for the current cart. You’ll review it before placing an order.'
    default: return null
  }
}

const errorLabels = {
  ACTION_NOT_AUTHORIZED: 'Awaiting your confirmation',
  INVALID_REQUEST: 'Invalid tool arguments',
  BUDGET_EXCEEDED: 'Cart budget exceeded',
  INSUFFICIENT_STOCK: 'Insufficient stock',
  UNKNOWN_TOOL: 'Tool unavailable',
  NOT_FOUND: 'Product or resource unavailable',
}

export function toolSummary({ tool, code, result }) {
  if (code) return errorLabels[code] ?? code.replaceAll('_', ' ').toLowerCase()
  if (!result) return 'No details returned'
  if (tool === 'prepareCheckout') return `Proposal #${result.id} · ${money(result.total, result.currency)}`
  if (tool === 'checkInventory') return `Product #${result.productId} · ${result.stockQuantity} in stock`
  if (Array.isArray(result)) return `${result.length} products returned`
  if (result.products) return `${result.products.length} products compared`
  if (result.items && result.total !== undefined) {
    return `${result.items.length} cart lines · ${money(result.total, result.currency)}`
  }
  if (result.items) return `${result.items.length} products returned`
  return result.name && result.unitPrice !== undefined ? `${result.name} · ${money(result.unitPrice, result.currency)}` : 'Completed'
}

export function comparisonsFrom(turn) {
  return (turn?.tools ?? []).flatMap(tool =>
    tool.tool === 'compareProducts' && tool.status === 'SUCCEEDED' && tool.result?.products ? [tool.result] : [])
}
