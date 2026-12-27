<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Select } from '@/components/ui'
import { PermissionButton } from '@/components/business'
import { hasPermission } from '@/directives/permission'
import { pushToast, toastError } from '@/composables/toast'
import { desktopApi, type DesktopRow, type SubscriptionView } from '../api'
import { delayText, nodeOptions } from '../utils/format'
import SubscriptionStatus from './SubscriptionStatus.vue'

/* 正在运行的桌面使用的订阅：当前节点、延迟和流量，可以直接换节点 */
const props = defineProps<{ row: DesktopRow }>()
const emit = defineEmits<{ (e: 'changed'): void }>()

const REFRESH = 10_000
const view = ref<SubscriptionView | null>(null)
const problem = ref('')
const busy = ref<'test' | 'refresh' | 'switch' | null>(null)
const node = ref(props.row.proxyNode ?? '')
watch(() => props.row.proxyNode, (value) => { node.value = value ?? '' })

const current = computed(() => view.value?.nodes.find(item => item.name === view.value?.current) ?? null)
const options = computed(() => nodeOptions(view.value?.nodes ?? [], node.value))

let timer = 0
let closed = false
async function poll() {
  // 正在测速或切换时，操作完成后会给出更新的结果
  if (!busy.value) {
    try {
      const data = await desktopApi.subscription(props.row.id)
      if (closed) return
      if (!busy.value) view.value = data
      problem.value = ''
    } catch (error) {
      if (closed) return
      problem.value = error instanceof Error ? error.message : '订阅状态读取失败'
    }
  }
  timer = window.setTimeout(poll, REFRESH)
}
onMounted(poll)
onBeforeUnmount(() => { closed = true; window.clearTimeout(timer) })

async function run(kind: 'test' | 'refresh') {
  busy.value = kind
  try {
    const data = await (kind === 'test' ? desktopApi.testNodes : desktopApi.refreshSubscription)(props.row.id)
    view.value = data
    if (kind === 'refresh') pushToast('订阅已更新')
    else if (data.untested) pushToast(`还有 ${data.untested} 个节点没测完，显示的是上次的延迟`, 'info')
    else pushToast('测速完成')
  } catch (error) {
    toastError(error, kind === 'test' ? '测速失败' : '订阅更新失败')
  } finally {
    busy.value = null
  }
}

async function switchTo(value: string) {
  const before = node.value
  if (value === before) return
  node.value = value
  busy.value = 'switch'
  try {
    await desktopApi.save(props.row.id, { proxyNode: value })
    view.value = await desktopApi.subscription(props.row.id)
    pushToast(value ? `已切换到 ${value}` : '已改为自动选择')
  } catch (error) {
    toastError(error, '节点切换失败')
  } finally {
    busy.value = null
    // 失败时配置可能已经保存，以列表里的为准
    emit('changed')
  }
}
</script>

<template>
  <section class="desk-panel" aria-label="订阅">
    <div class="desk-panel-head">
      <span class="desk-panel-title">订阅 <span class="soft">{{ row.subscriptionHost }}</span></span>
      <PermissionButton perm="desktop:instance:operate" variant="text" size="sm" icon="activity" :loading="busy === 'test'" :disabled="busy !== null" @click="run('test')">重新测速</PermissionButton>
      <PermissionButton perm="desktop:instance:operate" variant="text" size="sm" icon="refresh" :loading="busy === 'refresh'" :disabled="busy !== null" @click="run('refresh')">更新订阅</PermissionButton>
    </div>
    <template v-if="view">
      <div class="desk-node">
        <span class="soft">当前节点</span>
        <strong>{{ view.current ?? '没有可用的节点' }}</strong>
        <span v-if="current" :class="['tnum', current.delayMs !== null ? 'is-good' : current.tested ? 'is-bad' : 'soft']">{{ delayText(current) }}</span>
        <span v-if="view.current && !node" class="soft">自动选择</span>
      </div>
      <Select v-if="hasPermission('desktop:instance:edit')" :model-value="node" :options="options" filterable :disabled="busy !== null" empty-text="没有匹配的节点" @update:model-value="switchTo(String($event ?? ''))" />
      <SubscriptionStatus :view="view" />
    </template>
    <p v-else class="desk-hint">{{ problem || '正在读取节点…' }}</p>
  </section>
</template>
