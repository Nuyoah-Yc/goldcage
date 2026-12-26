<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import NavTree from './NavTree.vue'
import { navGroups } from '@/composables/auth'
import { appearance } from '@/composables/appearance'
import { slideThumb } from '@/composables/motion'
import { APP, type NavNode } from '@/data'
import { isBranch, leavesOf } from '@/utils/nav'

const emit = defineEmits<{ (e: 'navigate'): void }>()

const route = useRoute()
const router = useRouter()
const nav = ref<HTMLElement | null>(null)
const thumb = ref<HTMLElement | null>(null)

// 详情页等不进导航的页面，高亮其上级列表页
const activeKey = computed(() => String(route.meta.navKey ?? route.name ?? ''))
const hasActive = computed(() => navGroups.value.some(g => g.items.some(i => i.key === activeKey.value)))

/* ── 下级目录展开状态：进入页面时自动展开所在目录 ── */
const opened = ref(new Set<string>())
function toggle(key: string) {
  const next = new Set(opened.value)
  if (!next.delete(key)) next.add(key)
  opened.value = next
}
function reveal(nodes: NavNode[], next: Set<string>) {
  for (const node of nodes) {
    if (!isBranch(node) || !leavesOf(node.children).some(leaf => leaf.key === activeKey.value)) continue
    next.add(node.key)
    reveal(node.children, next)
  }
}
watch([activeKey, navGroups], () => {
  const next = new Set(opened.value)
  navGroups.value.forEach(group => reveal(group.nodes, next))
  opened.value = next
}, { immediate: true })

function go(path: string) {
  emit('navigate')
  if (route.path !== path) router.push(path)
}

function sync(instant = false) {
  const target = nav.value?.querySelector<HTMLElement>('.nav-item.is-active') ?? null
  slideThumb(thumb.value, target, 'y', instant)
}

let observer: ResizeObserver | null = null
onMounted(() => {
  nextTick(() => sync(true))
  observer = new ResizeObserver(() => sync(true))
  if (nav.value) observer.observe(nav.value)
})
onBeforeUnmount(() => observer?.disconnect())
watch([activeKey, opened], () => nextTick(() => sync()))
watch(() => [navGroups.value, appearance.railCollapsed], () => nextTick(() => sync(true)), { deep: true })
</script>

<template>
  <aside class="rail m-rail" aria-label="主导航">
    <div class="rail-brand">
      <span class="brand-mark" aria-hidden="true"><span class="brand-dot" /></span>
      <div class="brand-text">
        <div class="brand-name">{{ APP.shortName }}</div>
        <div class="brand-sub">{{ APP.subtitle }}</div>
      </div>
    </div>

    <nav ref="nav" class="rail-nav">
      <span v-show="hasActive" ref="thumb" class="nav-thumb m-pill" aria-hidden="true" />
      <div v-for="group in navGroups" :key="group.key" class="nav-group">
        <div v-if="!group.single" class="nav-group-title">{{ group.label }}</div>
        <NavTree :nodes="group.nodes" :active-key="activeKey" :opened="opened" @go="go" @toggle="toggle" />
      </div>
    </nav>

    <div class="rail-foot">
      <span class="nav-label faint" style="font-size: 11px; padding: 0 10px">{{ APP.version }}</span>
    </div>
  </aside>
</template>
