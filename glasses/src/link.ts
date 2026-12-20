import type { Action, HudItem, HudState } from './types'

/** The ClearSight app on the same phone serves this page and answers here. */
export const PHONE = 'http://127.0.0.1:8738'

export class NotPaired extends Error {}
export class Offline extends Error {}

export interface Storage {
  get(key: string): Promise<string>
  set(key: string, value: string): Promise<void>
}

const TOKEN_KEY = 'clearsight_token'

/** Talks to the phone app. Every data call carries the token you approved when pairing. */
export class Link {
  private token = ''

  constructor(private storage: Storage, private base = PHONE, private fetcher: typeof fetch = (...a) => fetch(...a)) {}

  async load(): Promise<boolean> {
    this.token = (await this.storage.get(TOKEN_KEY).catch(() => '')) || ''
    return this.token.length > 0
  }

  get paired() {
    return this.token.length > 0
  }

  async forget() {
    this.token = ''
    await this.storage.set(TOKEN_KEY, '')
  }

  private async call<T>(path: string, init?: RequestInit): Promise<T> {
    let res: Response
    try {
      res = await this.fetcher(`${this.base}${path}`, {
        ...init,
        cache: 'no-store',
        headers: { 'content-type': 'application/json', 'x-clearsight-token': this.token, ...(init?.headers ?? {}) },
      })
    } catch {
      throw new Offline()
    }
    if (res.status === 401) throw new NotPaired()
    if (!res.ok) throw new Offline()
    return (await res.json()) as T
  }

  async healthy(): Promise<boolean> {
    try {
      const r = await this.fetcher(`${this.base}/api/health`, { cache: 'no-store' })
      return r.ok
    } catch {
      return false
    }
  }

  /** Asks the phone to pair. Resolves once you answer there; false if you said no or it timed out. */
  async pair(wait = (ms: number) => new Promise((r) => setTimeout(r, ms)), tries = 150): Promise<boolean> {
    const { id } = await this.call<{ id: string }>('/api/pair', { method: 'POST', body: '{}' })
    for (let i = 0; i < tries; i++) {
      await wait(2000)
      const r = await this.call<{ status: string; token?: string }>(`/api/pair?id=${encodeURIComponent(id)}`)
      if (r.status === 'approved' && r.token) {
        this.token = r.token
        await this.storage.set(TOKEN_KEY, r.token)
        return true
      }
      if (r.status === 'denied') return false
    }
    return false
  }

  state() {
    return this.call<HudState>('/api/state')
  }

  held() {
    return this.call<HudItem[]>('/api/held')
  }

  item(id: string) {
    return this.call<HudItem>(`/api/item/${encodeURIComponent(id)}`)
  }

  feedback(id: string, action: Action) {
    return this.call<{ ok: boolean }>('/api/feedback', { method: 'POST', body: JSON.stringify({ id, action }) })
  }

  cycleMode() {
    return this.call<HudState>('/api/mode', { method: 'POST', body: JSON.stringify({ mode: 'CYCLE' }) })
  }
}
