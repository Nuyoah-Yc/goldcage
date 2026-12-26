import type { PageResult, QueryParams } from '../api'

/** 后端分页上限（PageQuery.MAX_PAGE_SIZE），超过会被截断 */
export const MAX_PAGE_SIZE = 100

/** 按 total 逐页取完全部记录，供不分页的视图使用 */
export async function fetchAllPages<T>(fetchPage: (query: QueryParams) => Promise<PageResult<T>>): Promise<T[]> {
  const rows: T[] = []
  for (let pageNum = 1; ; pageNum += 1) {
    const page = await fetchPage({ pageNum, pageSize: MAX_PAGE_SIZE })
    rows.push(...page.rows)
    if (!page.rows.length || rows.length >= page.total) return rows
  }
}
