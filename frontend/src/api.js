export class ApiError extends Error {
  constructor(status, data) {
    super(data?.detail || data?.assistant?.content || 'The request failed. Please try again.')
    this.status = status
    this.data = data
  }
}

export async function api(path, { method = 'GET', body, csrf, signal } = {}) {
  const headers = { Accept: 'application/json' }
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (csrf) headers['X-CSRF-Token'] = csrf
  const response = await fetch('/api' + path, {
    method, headers, signal, body: body === undefined ? undefined : JSON.stringify(body),
  })
  const data = await response.json().catch(() => null)
  if (!response.ok || data === null) throw new ApiError(response.status, data)
  return data
}
