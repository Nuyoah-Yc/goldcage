const PREFIX = 'desktop.hardware.'

export const isHardwareConfig = (key: string) => key.trim().toLowerCase().startsWith(PREFIX)

/** 导入时接受桌面上用的短标识，也允许粘贴完整参数键名。 */
export function hardwareId(input: string): string {
  const key = input.trim().toLowerCase()
  const id = key.startsWith(PREFIX) ? key.slice(PREFIX.length) : key
  return /^[a-z0-9][a-z0-9_-]{0,63}$/.test(id) ? id : ''
}

const models = ['cpuModel', 'diskModel', 'boardVendor', 'boardName']
const serials = ['diskSerial', 'boardSerial']
const lists = ['networkAdapters', 'monitors', 'gpuModels']
const fields = new Set([...models, ...serials, ...lists, 'cpuCores', 'threadsPerCore', 'diskSizeGb', 'memoryMb', 'logicalProcessors'])

/** 文件读取和保存共用同一套校验。编辑时便于阅读，提交时去掉格式化的空白。 */
export function hardwareJson(text: string, pretty = false): string {
  let data: Record<string, unknown>
  try {
    data = JSON.parse(text.trim())
  } catch {
    throw new Error('无法解析硬件配置，请检查 UTF-8 编码和 JSON 格式')
  }
  if (!data || typeof data !== 'object' || Array.isArray(data)) throw new Error('硬件配置必须是一个 JSON 对象')
  if (Object.keys(data).some(key => !fields.has(key))) throw new Error('包含不支持的字段，请选择采集工具生成的硬件 JSON')

  function model(value: unknown, name: string) {
    if (typeof value !== 'string' || !value.trim() || value.length > 128 || /\p{Cc}/u.test(value)) {
      throw new Error(`${name} 须为 1 到 128 个字符的文本，不能包含控制字符`)
    }
  }
  function integer(key: string, min: number, max: number) {
    const value = data[key]
    if (typeof value !== 'number' || !Number.isInteger(value) || value < min || value > max) {
      throw new Error(`${key} 须为 ${min} 到 ${max} 的整数`)
    }
    return value
  }
  for (const key of models) model(data[key], key)
  for (const key of serials) if (data[key] != null && data[key] !== '') model(data[key], key)
  const cores = integer('cpuCores', 1, 256)
  const threads = integer('threadsPerCore', 1, 2)
  integer('diskSizeGb', 1, 1_048_576)
  if (data.memoryMb != null) integer('memoryMb', 1, 2_147_483_647)
  if (data.logicalProcessors != null) integer('logicalProcessors', cores, cores * threads)
  for (const key of lists) {
    const items = data[key]
    if (items === undefined) continue
    if (!Array.isArray(items) || items.length > 16) throw new Error(`${key} 须为最多 16 项的文本数组`)
    for (const item of items) model(item, key)
  }
  const value = JSON.stringify(data)
  if (value.length > 8192) throw new Error('去掉格式空白后的硬件配置不能超过 8192 个字符')
  return pretty ? JSON.stringify(data, null, 2) : value
}
