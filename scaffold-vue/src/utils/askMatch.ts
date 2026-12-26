/* 本地规则问答的匹配与权限码解析（纯函数），不调用 AI。 */
export interface IntentPattern { id: string; patterns: RegExp[] }

/** 返回第一个命中的意图 ID；都不命中返回 null（交给关键词检索） */
export function matchIntent(question: string, intents: IntentPattern[]) {
  const q = question.trim()
  if (!q) return null
  return intents.find(intent => intent.patterns.some(p => p.test(q)))?.id ?? null
}

/** 问句关键词：英文 / 键名片段整词保留，中文没有空格分词，按 4→2 字滑窗切片 */
export function keywordsOf(text: string) {
  const words = new Set<string>()
  for (const run of text.toLowerCase().match(/[a-z][\w.]+|[一-龥\d]{2,}/g) ?? []) {
    if (/^[a-z]/.test(run)) { words.add(run); continue }
    for (let len = Math.min(4, run.length); len >= 2; len--)
      for (let i = 0; i + len <= run.length; i++) words.add(run.slice(i, i + len))
  }
  return [...words]
}

/** 按关键词给记录排序：先比最长命中，再比命中个数；没有命中的不返回 */
export function rankByKeywords<T>(rows: T[], text: string, textOf: (row: T) => string): T[] {
  const words = keywordsOf(text)
  return rows
    .map((row) => {
      const target = textOf(row).toLowerCase()
      const hits = words.filter(w => target.includes(w))
      return { row, hits: hits.length, longest: Math.max(0, ...hits.map(h => h.length)) }
    })
    .filter(s => s.hits > 0)
    .sort((a, b) => b.longest - a.longest || b.hits - a.hits)
    .map(s => s.row)
}

const VERBS: Array<[RegExp, string]> = [
  [/删除|删掉|移除/, 'remove'],
  [/新增|添加|创建|新建/, 'add'],
  [/修改|编辑|更新/, 'edit'],
  [/导出/, 'list'],
  [/重置密码/, 'resetPwd'],
  [/查看|查询|访问|看到/, 'list'],
]
const OBJECTS: Array<[RegExp, string]> = [
  [/用户|账号/, 'system:user'],
  [/角色/, 'system:role'],
  [/菜单/, 'system:menu'],
  [/部门/, 'system:dept'],
  [/岗位/, 'system:post'],
  [/字典/, 'system:dict'],
  [/参数|配置/, 'system:config'],
  [/操作日志/, 'monitor:operlog'],
  [/登录日志/, 'monitor:loginlog'],
]

/** 「谁能删除用户」→ system:user:remove；问题里直接写了权限码则原样返回 */
export function permissionFromQuestion(question: string) {
  const code = question.match(/[a-z]+:[a-z]+:[a-zA-Z]+/)
  if (code) return code[0]
  const verb = VERBS.find(([re]) => re.test(question))?.[1]
  const object = OBJECTS.find(([re]) => re.test(question))?.[1]
  return verb && object ? `${object}:${verb}` : null
}
