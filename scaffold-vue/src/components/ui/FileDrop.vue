<script setup lang="ts">
import { ref } from 'vue'
import Icon from '@/components/Icon.vue'

/* 选文件的区域：点击或拖入。只负责拿到文件，上传见 FileUpload，导入见 ImportDialog。
   根节点是 <label>，放进 Field 时给 Field 加 group。 */
const props = defineProps<{
  accept?: string
  multiple?: boolean
  disabled?: boolean
  title?: string
  hint?: string
}>()
const emit = defineEmits<{ (e: 'pick', files: File[]): void }>()

const over = ref(false)

function send(list: FileList | null | undefined) {
  const files = Array.from(list ?? [])
  if (props.disabled || !files.length) return
  emit('pick', props.multiple ? files : files.slice(0, 1))
}

function onChange(event: Event) {
  const input = event.target as HTMLInputElement
  send(input.files)
  // 清空后，再次选择同一个文件也能触发
  input.value = ''
}

function onDrop(event: DragEvent) {
  over.value = false
  send(event.dataTransfer?.files)
}
</script>

<template>
  <label
    :class="['file-drop', over && !disabled && 'is-over', disabled && 'is-disabled']"
    @dragover.prevent="over = true"
    @dragleave="over = false"
    @drop.prevent="onDrop"
  >
    <input type="file" :accept="accept" :multiple="multiple" :disabled="disabled" @change="onChange" />
    <Icon name="upload" :size="20" />
    <span class="file-drop-title">{{ title ?? '点击选择文件，或拖到这里' }}</span>
    <span v-if="hint" class="file-drop-hint">{{ hint }}</span>
  </label>
</template>
