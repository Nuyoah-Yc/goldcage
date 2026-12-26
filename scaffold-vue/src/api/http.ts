export interface ApiResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

export interface HttpClientOptions {
  baseUrl?: string
  tokenProvider?: () => string | null
  fetcher?: typeof fetch
}

export interface HttpClient {
  get<T>(path: string, query?: QueryParams): Promise<T>
  post<T>(path: string, body?: unknown): Promise<T>
  put<T>(path: string, body?: unknown): Promise<T>
  delete<T>(path: string): Promise<T>
  /** 以表单方式上传单个文件，字段名为 file */
  upload<T>(path: string, file: File): Promise<T>
  download(path: string, query?: QueryParams): Promise<Blob>
  /** 打开持续返回内容的响应（如 SSE），由调用方逐段读取 body；用 signal 断开 */
  open(path: string, signal: AbortSignal): Promise<Response>
}

export type QueryParams = Record<string, string | number | boolean | null | undefined>

export class ApiError extends Error {
  code: number
  status: number
  traceId?: string

  constructor(message: string, code: number, status: number, traceId?: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
    this.traceId = traceId
  }
}

let unauthorizedHandler: (() => void) | null = null

/** 登录失效（401）时的统一处理，由路由层注册 */
export function setUnauthorizedHandler(handler: (() => void) | null) {
  unauthorizedHandler = handler
}

export function createHttpClient(options: HttpClientOptions = {}): HttpClient {
  const baseUrl = normalizeBaseUrl(options.baseUrl ?? defaultBaseUrl())
  const tokenProvider = options.tokenProvider ?? authSession.token
  const fetcher = options.fetcher ?? fetch

  /** 请求期间已换了登录身份时忽略。本地判定过期后令牌为空，同样要回到登录页。 */
  function onUnauthorized(token: string | null) {
    if (token === tokenProvider()) unauthorizedHandler?.()
  }

  async function request<T>(method: string, path: string, body?: unknown, query?: QueryParams): Promise<T> {
    const headers: Record<string, string> = { Accept: 'application/json' }
    const token = tokenProvider()
    if (token) headers.Authorization = `Bearer ${token}`
    const init: RequestInit = { method, headers }
    if (body instanceof FormData) {
      // 不设置 Content-Type，由浏览器补上表单分隔符
      init.body = body
    } else if (body !== undefined) {
      headers['Content-Type'] = 'application/json'
      init.body = JSON.stringify(body)
    }

    const response = await fetcher(buildUrl(baseUrl, path, query), init)
    const payload = await parseJson<ApiResponse<T>>(response)
    if (!response.ok || payload.code !== 200) {
      if (payload.code === 401 || response.status === 401) onUnauthorized(token)
      throw new ApiError(payload.message || '请求失败', payload.code || response.status, response.status, payload.traceId)
    }
    return payload.data
  }

  /** 返回未读取的响应；失败时按统一结构解析错误 */
  async function raw(path: string, query: QueryParams | undefined, accept: string, fallback: string, signal?: AbortSignal): Promise<Response> {
    const headers: Record<string, string> = { Accept: accept }
    const token = tokenProvider()
    if (token) headers.Authorization = `Bearer ${token}`

    const response = await fetcher(buildUrl(baseUrl, path, query), signal ? { method: 'GET', headers, signal } : { method: 'GET', headers })
    if (!response.ok) {
      const payload = await parseJson<ApiResponse<unknown>>(response)
      if (payload.code === 401 || response.status === 401) onUnauthorized(token)
      throw new ApiError(payload.message || fallback, payload.code || response.status, response.status, payload.traceId)
    }
    return response
  }

  async function download(path: string, query?: QueryParams): Promise<Blob> {
    return (await raw(path, query, '*/*', '下载失败')).blob()
  }

  return {
    get: (path, query) => request('GET', path, undefined, query),
    post: (path, body) => request('POST', path, body),
    put: (path, body) => request('PUT', path, body),
    delete: (path) => request('DELETE', path),
    upload: (path, file) => {
      const form = new FormData()
      form.append('file', file)
      return request('POST', path, form)
    },
    download,
    open: (path, signal) => raw(path, undefined, 'text/event-stream', '连接失败', signal),
  }
}

function normalizeBaseUrl(value: string) {
  return value.endsWith('/') ? value.slice(0, -1) : value
}

function defaultBaseUrl() {
  return ((import.meta as ImportMeta & { env?: { VITE_API_BASE_URL?: string } }).env?.VITE_API_BASE_URL) || '/api'
}

function buildUrl(baseUrl: string, path: string, query?: QueryParams) {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`
  const queryString = query ? toQueryString(query) : ''
  return `${baseUrl}${normalizedPath}${queryString ? `?${queryString}` : ''}`
}

function toQueryString(query: QueryParams) {
  const params = new URLSearchParams()
  Object.entries(query).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      params.set(key, String(value))
    }
  })
  return params.toString()
}

async function parseJson<T>(response: Response): Promise<T> {
  const text = await response.text()
  if (!text) {
    return { code: response.status, message: response.statusText, data: null } as T
  }
  try {
    return JSON.parse(text) as T
  } catch {
    // 后端重启时，由 nginx 返回的 502 是一段 HTML
    throw new ApiError('服务暂时不可用，请稍后重试', response.status, response.status)
  }
}

import { authSession } from './session.ts'

export const httpClient = createHttpClient()
