<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import { hasPermission } from '@/directives/permission'
import { desktopApi } from '../api'

/* 桌面画面预览：可见时定时取一张缩略图。没有权限、未运行或取图失败时显示占位。 */
const props = withDefaults(defineProps<{
  id: number
  running: boolean
  /** 刷新间隔（毫秒） */
  interval?: number
  /** 取画面的接口；不传时用管理端的，需要相应权限 */
  source?: (id: number) => Promise<Blob>
}>(), {
  interval: 6000,
})

const box = ref<HTMLElement | null>(null)
const src = ref('')
let timer = 0
let visible = false
let loading = false
let disposed = false

function show(url: string) {
  if (src.value) URL.revokeObjectURL(src.value)
  src.value = url
}

async function load() {
  window.clearTimeout(timer)
  if (!props.running || !visible || loading || disposed || (!props.source && !hasPermission('desktop:instance:screen'))) return
  if (!document.hidden) {
    loading = true
    try {
      const blob = await (props.source ?? desktopApi.screen)(props.id)
      if (!disposed && props.running) show(URL.createObjectURL(blob))
    } catch {
      // 桌面刚启动或正在切换分辨率时可能取不到，下一轮再试
    } finally {
      loading = false
    }
  }
  if (!disposed) timer = window.setTimeout(load, props.interval)
}

let observer: IntersectionObserver | null = null
onMounted(() => {
  observer = new IntersectionObserver(([entry]) => {
    visible = entry.isIntersecting
    if (visible) load()
  })
  if (box.value) observer.observe(box.value)
})
onBeforeUnmount(() => {
  disposed = true
  observer?.disconnect()
  window.clearTimeout(timer)
  show('')
})
watch(() => props.running, (running) => { if (running) load(); else show('') })
</script>

<template>
  <div ref="box" :class="['screen', !src && 'is-empty']">
    <Transition name="screen-fade"><img v-if="src" :src="src" alt="桌面当前画面" draggable="false"></Transition>
    <span v-if="!src" class="screen-idle"><Icon name="monitor" :size="30" :stroke="1.2" /></span>
    <slot />
  </div>
</template>
