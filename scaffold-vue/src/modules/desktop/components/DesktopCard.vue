<script setup lang="ts">
import { computed } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button } from '@/components/ui'
import { PermissionButton } from '@/components/business'
import { hasPermission } from '@/directives/permission'
import type { DesktopRow, DesktopStatus, RuntimeView } from '../api'
import type { UsageHistory } from '../runtime'
import { isSubmitting, openDesktop, operate } from '../actions'
import { allowedActions, formatGb, formatRate, formatUptime, STATUS, userNames } from '../utils/format'
import DesktopScreen from './DesktopScreen.vue'
import LiveTrace from './LiveTrace.vue'
import StatusBadge from './StatusBadge.vue'

const props = defineProps<{
  row: DesktopRow
  runtime: RuntimeView | null
  history?: UsageHistory
  now: number
}>()
const emit = defineEmits<{ (e: 'detail'): void; (e: 'edit'): void; (e: 'remove'): void }>()

const status = computed<DesktopStatus>(() => props.runtime?.status ?? 'unknown')
const can = computed(() => allowedActions(status.value))
const usage = computed(() => props.runtime?.usage ?? null)
const canOpen = computed(() => can.value.open && hasPermission('desktop:instance:connect'))
/** 一句话说明当前最需要关注的事 */
const note = computed(() => {
  const item = props.runtime
  if (!item) return null
  if (STATUS[item.status].busy) return { tone: 'busy', text: item.step ?? STATUS[item.status].label }
  if (item.error) return { tone: 'danger', text: item.error }
  if (item.status === 'error') return { tone: 'danger', text: item.step ?? '状态异常' }
  if (item.warning) return { tone: 'danger', text: item.warning }
  if (item.status === 'running' && item.pendingRestart) return { tone: 'info', text: '配置已修改，重启后生效' }
  if (item.status === 'running' && item.imageOutdated) return { tone: 'info', text: '镜像已更新，重启后使用新版本' }
  return null
})
</script>

<template>
  <article class="desk-card m-surface" :aria-label="row.name">
    <DesktopScreen :id="row.id" :running="status === 'running'">
      <div class="desk-overlay">
        <StatusBadge :status="status" />
        <span v-if="status === 'running' && runtime?.startedAt" class="desk-uptime tnum">{{ formatUptime(runtime.startedAt, now) }}</span>
      </div>
      <button v-if="canOpen" type="button" class="desk-open" :aria-label="`打开 ${row.name}`" @click="openDesktop(row, runtime)">
        <span><Icon name="external" :size="16" />打开桌面</span>
      </button>
    </DesktopScreen>

    <div class="desk-body">
      <div class="desk-title">
        <button type="button" class="link-btn desk-name" @click="emit('detail')">{{ row.name }}</button>
        <span class="desk-meta">{{ row.hostname }}<i />{{ row.lanAccess ? '局域网' : '仅本机' }}<template v-if="row.users.length"><i /><span class="ellipsis" :title="`使用人：${userNames(row.users)}`">{{ userNames(row.users) }}</span></template></span>
      </div>

      <p v-if="note" :class="['desk-note', `is-${note.tone}`]" :title="note.text" role="status">
        <span v-if="note.tone === 'busy'" class="spinner" aria-hidden="true" />
        <Icon v-else :name="note.tone === 'danger' ? 'alert' : 'info'" :size="14" />
        <span>{{ note.text }}</span>
      </p>

      <div v-if="usage" class="desk-traces">
        <LiveTrace label="CPU" :value="`${usage.cpuPercent.toFixed(0)}%`" :values="history?.cpu ?? []" :max="100" />
        <LiveTrace label="内存" :value="`${formatGb(usage.memoryBytes)} / ${formatGb(usage.memoryLimitBytes)} GB`" :values="history?.memory ?? []" :max="100" tone="lime" />
        <LiveTrace label="网络" :value="`↓ ${formatRate(usage.rxRate)}`" :values="history?.rx ?? []" :secondary="history?.tx ?? []" />
      </div>
      <dl v-else class="desk-facts">
        <div><dt>内存上限</dt><dd class="tnum">{{ (row.memoryMb / 1024).toFixed(row.memoryMb % 1024 ? 1 : 0) }} GB</dd></div>
        <div><dt>时区</dt><dd>{{ row.timezone }}</dd></div>
        <div><dt>上网方式</dt><dd>{{ row.proxyType === 'direct' ? '直连' : `${row.proxyHost}:${row.proxyPort}` }}</dd></div>
      </dl>

      <div class="desk-actions">
        <Button v-if="canOpen" variant="primary" size="sm" icon="external" @click="openDesktop(row, runtime)">打开桌面</Button>
        <PermissionButton v-else-if="can.start" perm="desktop:instance:operate" variant="primary" size="sm" icon="play" :loading="isSubmitting(row.id)" @click="operate(row, 'start')">启动</PermissionButton>
        <PermissionButton v-if="can.stop" perm="desktop:instance:operate" size="sm" icon="stop" :disabled="isSubmitting(row.id)" @click="operate(row, 'stop')">{{ status === 'starting' ? '取消启动' : '停止' }}</PermissionButton>
        <span class="desk-spacer" />
        <PermissionButton v-if="can.restart" perm="desktop:instance:operate" icon-only icon="refresh" label="重启" @click="operate(row, 'restart')" />
        <PermissionButton perm="desktop:instance:edit" icon-only icon="edit" label="编辑" @click="emit('edit')" />
        <PermissionButton v-if="can.remove" perm="desktop:instance:remove" icon-only icon="trash" label="删除" danger @click="emit('remove')" />
      </div>
    </div>
  </article>
</template>
