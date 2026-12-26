<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import FileDrop from '@/components/ui/FileDrop.vue'
import IconButton from '@/components/ui/IconButton.vue'
import { ApiError, filesApi, type UploadedFile } from '@/api'
import { fileProblem, formatSize } from '@/utils/file'

/* ============================================================
   文件上传：选中即上传到统一文件接口，v-model 为已上传的文件列表。
   业务表单保存 url（或 id）即可；移除只是从表单里去掉，不删除已上传的文件。
   放进 Field 时给 Field 加 group。
   ============================================================ */
const props = withDefaults(defineProps<{
  modelValue: UploadedFile[]
  /** 允许的扩展名，如 .pdf,.docx；不传则以后端允许的类型为准 */
  accept?: string
  maxSizeMb?: number
  /** 最多保留几个文件；为 1 时新文件替换旧文件 */
  limit?: number
  hint?: string
  disabled?: boolean
}>(), {
  maxSizeMb: 20,
  limit: 1,
})
const emit = defineEmits<{
  (e: 'update:modelValue', value: UploadedFile[]): void
  /** 上传进行中为 true，表单可据此暂时禁用保存 */
  (e: 'busy', value: boolean): void
}>()

interface Task { key: number; file: File; error?: string }
const files = ref<UploadedFile[]>([...props.modelValue])
const tasks = ref<Task[]>([])
const busy = ref(false)
let nextKey = 0
let disposed = false

watch(() => props.modelValue, (value) => { files.value = [...value] })
watch(busy, value => emit('busy', value))
onBeforeUnmount(() => { disposed = true })

const tip = computed(() => props.hint ?? [
  props.accept && `支持 ${props.accept.split(',').map(s => s.trim()).join('、')}`,
  `单个不超过 ${props.maxSizeMb} MB`,
  props.limit > 1 && `最多 ${props.limit} 个`,
].filter(Boolean).join('，'))
const full = computed(() => props.limit > 1 && files.value.length >= props.limit)

function update(value: UploadedFile[]) {
  files.value = value
  emit('update:modelValue', value)
}

/** 逐个上传：某个失败不影响其余，失败项留在列表里说明原因 */
async function add(picked: File[]) {
  const room = props.limit === 1 ? 1 : props.limit - files.value.length - tasks.value.filter(t => !t.error).length
  const added = picked.map((file, i): Task => ({
    key: ++nextKey,
    file,
    error: i >= room ? `最多上传 ${props.limit} 个文件` : fileProblem(file, props),
  }))
  tasks.value = [...tasks.value.filter(t => !t.error), ...added]
  if (busy.value) return
  busy.value = true
  for (let task = pending(); task && !disposed; task = pending()) await run(task)
  busy.value = false
}

const pending = () => tasks.value.find(t => !t.error)

async function run(task: Task) {
  try {
    const uploaded = await filesApi.upload(task.file)
    if (disposed) return
    tasks.value = tasks.value.filter(t => t.key !== task.key)
    update(props.limit === 1 ? [uploaded] : [...files.value, uploaded])
  } catch (error) {
    const message = error instanceof ApiError ? error.message : '上传失败，请检查网络后重试'
    tasks.value = tasks.value.map(t => (t.key === task.key ? { ...t, error: message } : t))
  }
}
</script>

<template>
  <div class="file-upload">
    <FileDrop :accept="accept" :multiple="limit > 1" :disabled="disabled || full" :title="full ? '已达到数量上限' : undefined" :hint="tip" @pick="add" />
    <ul v-if="files.length || tasks.length" class="file-list" aria-live="polite">
      <li v-for="f in files" :key="f.id" class="file-item">
        <Icon name="file" :size="15" />
        <span class="file-name ellipsis" :title="f.name">{{ f.name }}</span>
        <span class="file-meta tnum">{{ formatSize(f.size) }}</span>
        <IconButton v-if="!disabled" name="x" :label="`移除 ${f.name}`" small :size="14" @click="update(files.filter(x => x.id !== f.id))" />
      </li>
      <li v-for="t in tasks" :key="`t${t.key}`" :class="['file-item', t.error ? 'is-failed' : 'is-loading']">
        <Icon :name="t.error ? 'alert' : 'upload'" :size="15" />
        <span class="file-name ellipsis" :title="t.file.name">{{ t.file.name }}</span>
        <span class="file-meta">{{ t.error ?? '上传中…' }}</span>
        <IconButton v-if="t.error" name="x" :label="`移除 ${t.file.name}`" small :size="14" @click="tasks = tasks.filter(x => x.key !== t.key)" />
      </li>
    </ul>
  </div>
</template>
