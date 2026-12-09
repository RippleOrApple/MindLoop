/** 请求后端业务接口并将错误转成可显示的中文消息。 */
export async function api<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const res = await fetch('/api/v1' + path, {
    method,
    headers: body === undefined || body instanceof FormData ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined || body instanceof FormData ? body : JSON.stringify(body),
  })
  const result = await res.json()
  if (!res.ok || result.code !== 0) throw new Error(result.message || '请求失败，请重试')
  return result.data as T
}

/** 读取对话流，按事件类型转发增量并确认后端已存储。 */
export async function chat(id: number, chatMode: string, message: string, delta: (text: string) => void) {
  const res = await fetch('/api/v1/practice/sessions/' + id + '/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify({ chatMode, message }),
  })
  if (!res.ok || !res.body) throw new Error('无法开启对话，请重试')
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer = ''
  let done = false
  let remaining: number | undefined
  try {
    while (true) {
      const part = await reader.read()
      if (part.done) break
      buffer += part.value
      const events = buffer.split(/\r?\n\r?\n/)
      buffer = events.pop() || ''
      for (const event of events) {
        const name = event.match(/^event:\s*(.*)$/m)?.[1]?.trim()
        const lines = event.split(/\r?\n/).filter(line => line.startsWith('data:'))
        if (!lines.length) continue
        const data = JSON.parse(lines.map(line => line.slice(5).trimStart()).join('\n'))
        if (name === 'delta') delta(data.content)
        if (name === 'done') {
          done = true
          remaining = data.remainingSubQuestions
        }
        if (name === 'error') throw new Error(data.message)
      }
    }
    if (!done) throw new Error('回复未接收完整，请重试')
    return remaining
  } finally {
    await reader.cancel().catch(() => undefined)
    reader.releaseLock()
  }
}
