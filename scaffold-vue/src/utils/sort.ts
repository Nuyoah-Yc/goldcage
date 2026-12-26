/** 列表排序：field 对应后端的 sortField，取值以各列表后端声明的可排序字段为准 */
export interface SortState { field: string; order: 'asc' | 'desc' }

/** 点击表头：升序 → 降序 → 恢复默认顺序 */
export function nextSort(current: SortState | null, field: string): SortState | null {
  if (current?.field !== field) return { field, order: 'asc' }
  return current.order === 'asc' ? { field, order: 'desc' } : null
}
