// What the ClearSight phone app sends. Mirrors HudState and HudItem in LinkServer.kt.

export interface HudItem {
  id: string
  app: string
  who: string
  title: string
  text: string
  reason: string
  time: number
  pinned: boolean
  shown: boolean
}

export interface HudNext {
  title: string
  begin: number
  end: number
  location: string
  until: string
}

export interface HudState {
  v: number
  now: number
  mode: string
  modeLabel: string
  manual: boolean
  next: HudNext | null
  inMeeting: boolean
  top: HudItem[]
  heldCount: number
  latest: HudItem | null
  breakAt: number
  appVersion: string
}

/** What you can tell ClearSight about one item, from the glasses. */
export type Action =
  | 'open' | 'hold' | 'ignore'
  | 'more' | 'less' | 'always' | 'wait' | 'after6' | 'notdriving' | 'pin' | 'never'
