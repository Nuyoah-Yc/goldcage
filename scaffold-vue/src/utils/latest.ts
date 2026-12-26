/**
 * 只采用最后一次请求的结果。连续切换条件时，先发出、后返回的旧响应不会覆盖新的：
 *
 *   const latest = createLatest()
 *   const isLatest = latest()
 *   const data = await fetchData()
 *   if (!isLatest()) return
 */
export function createLatest() {
  let current = 0
  return () => {
    const id = ++current
    return () => id === current
  }
}
