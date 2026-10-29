import { useEffect, useState } from 'react'

export type WorkflowRoute =
  | { page: 'list' }
  | { page: 'editor'; workflowId: string }

function parseRoute(pathname: string): WorkflowRoute {
  const match = pathname.match(/^\/workflows\/([^/]+)\/?$/)

  if (match) {
    try {
      return {
        page: 'editor',
        workflowId: decodeURIComponent(match[1]),
      }
    } catch {
      return { page: 'list' }
    }
  }

  return { page: 'list' }
}

export function useWorkflowRoute() {
  const [pathname, setPathname] = useState(window.location.pathname)

  useEffect(() => {
    const handlePopState = () => setPathname(window.location.pathname)
    window.addEventListener('popstate', handlePopState)

    return () => window.removeEventListener('popstate', handlePopState)
  }, [])

  const navigate = (path: string) => {
    window.history.pushState(null, '', path)
    setPathname(path)
  }

  return {
    route: parseRoute(pathname),
    navigate,
  }
}
