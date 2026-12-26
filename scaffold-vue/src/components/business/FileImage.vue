<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { filesApi } from '@/api'

/* 显示已上传的图片。文件接口需要登录，<img> 不能直接用 url，这里带登录凭证取回内容再显示。 */
const props = defineProps<{ url: string; alt: string }>()

const src = ref('')
const failed = ref(false)
let version = 0

function release() {
  if (src.value) URL.revokeObjectURL(src.value)
  src.value = ''
}

watch(() => props.url, async (url) => {
  const current = ++version
  release()
  failed.value = false
  try {
    const blob = await filesApi.download(url)
    if (current === version) src.value = URL.createObjectURL(blob)
  } catch {
    if (current === version) failed.value = true
  }
}, { immediate: true })
onBeforeUnmount(() => {
  version += 1
  release()
})
</script>

<template>
  <img v-if="src" class="file-image" :src="src" :alt="alt" />
  <p v-else class="faint file-image-tip" role="status">{{ failed ? '图片加载失败' : '正在加载…' }}</p>
</template>
