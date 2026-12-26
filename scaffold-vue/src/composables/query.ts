import { watch } from 'vue'
import { useRoute, type LocationQuery } from 'vue-router'

/** 已经停留在本页时，再从命令面板或问答跳转过来，只有地址里的条件会变；这里负责重新应用。 */
export function onQueryChange(apply: (query: LocationQuery) => void) {
  const route = useRoute()
  const path = route.path
  watch(() => route.query, (query) => { if (route.path === path) apply(query) })
}

/** 取地址参数中的单个文本值 */
export const queryText = (value: LocationQuery[string]) => (typeof value === 'string' ? value : '')
