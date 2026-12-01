import { vi } from 'vitest'

type Reply = (init?: RequestInit) => Response | Promise<Response>

// Ersetzt fetch: Bekannte Adressen antworten mit dem hinterlegten JSON oder über
// die hinterlegte Funktion, alle anderen mit HTTP 404
export function stubApi(routes: Record<string, unknown>) {
  const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
    const answer = routes[url]
    if (answer === undefined) return new Response(null, { status: 404 })
    if (typeof answer === 'function') return (answer as Reply)(init)
    return Response.json(answer)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}
