import { useState, useSyncExternalStore } from 'react'

// From 1280px the sidebar starts expanded, below it a rail (same rule as service-skills).
const ROOMY = '(min-width: 80rem)'
const STORED = 'rwx.sidebar'

function useRoomy(): boolean {
  return useSyncExternalStore(
    (notify) => {
      const list = window.matchMedia(ROOMY)
      list.addEventListener('change', notify)
      return () => list.removeEventListener('change', notify)
    },
    () => window.matchMedia(ROOMY).matches,
  )
}

function storedChoice(): boolean | undefined {
  try {
    const value = localStorage.getItem(STORED)
    return value === 'rail' ? true : value === 'expanded' ? false : undefined
  } catch {
    return undefined
  }
}

/**
 * Sidebar collapsed state: follows the window width until the user toggles it, then the choice wins at every width.
 * The choice is kept per device in `localStorage`; when storage fails it lives in memory for the session.
 */
export function useSidebarCollapsed(): [boolean, (collapsed: boolean) => void] {
  const roomy = useRoomy()
  const [choice, setChoice] = useState(storedChoice)
  const choose = (collapsed: boolean) => {
    setChoice(collapsed)
    try {
      localStorage.setItem(STORED, collapsed ? 'rail' : 'expanded')
    } catch {
      // storage blocked: the choice stays in memory
    }
  }
  return [choice ?? !roomy, choose]
}
