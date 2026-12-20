import { OsEventTypeList, type EvenHubEvent } from '@evenrealities/even_hub_sdk'
import type { Input } from './app'

/** Turns the SDK's list, text and system events into a tap, a double tap or a long press. */
export function toInput(event: EvenHubEvent): Input | null {
  const e = event.listEvent ?? event.textEvent ?? event.sysEvent
  if (!e) return null
  const type = e.eventType ?? OsEventTypeList.CLICK_EVENT
  const index = event.listEvent?.currentSelectItemIndex
  switch (type) {
    case OsEventTypeList.CLICK_EVENT:
      return { kind: 'click', index }
    case OsEventTypeList.DOUBLE_CLICK_EVENT:
      return { kind: 'double', index }
    case OsEventTypeList.LONG_PRESS_EVENT:
      return { kind: 'long', index }
    default:
      return null
  }
}
