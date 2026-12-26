/* SSE 文本流解析。浏览器自带的 EventSource 不能携带登录令牌，所以用 fetch 读取后在这里拆成事件。 */
export interface SseEvent {
  event: string
  data: string
}

/** 返回逐段喂入文本的函数：每次给出已完整到达的事件，未完整的部分留到下一次。 */
export function createSseParser() {
  let buffer = ''
  return (chunk: string): SseEvent[] => {
    buffer += chunk
    const blocks = buffer.split(/\r?\n\r?\n/)
    buffer = blocks.pop() ?? ''
    return blocks.flatMap(parseBlock)
  }
}

function parseBlock(block: string): SseEvent[] {
  let event = 'message'
  const data: string[] = []
  for (const line of block.split(/\r?\n/)) {
    // 冒号开头是注释，用作心跳
    if (!line || line.startsWith(':')) continue
    const index = line.indexOf(':')
    const field = index === -1 ? line : line.slice(0, index)
    const value = index === -1 ? '' : line.slice(index + 1).replace(/^ /, '')
    if (field === 'event') event = value
    else if (field === 'data') data.push(value)
  }
  return data.length ? [{ event, data: data.join('\n') }] : []
}
