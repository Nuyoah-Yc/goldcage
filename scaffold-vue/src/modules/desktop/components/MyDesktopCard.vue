<script setup lang="ts">
import { computed } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button } from '@/components/ui'
import { myDesktopApi, type MyDesktop } from '../api'
import { isSubmitting, MY_LOCAL_ONLY, openMyDesktop, openOverNetwork, operate } from '../actions'
import { desktopAddress, networkAddress } from '../utils/address'
import { pushToast } from '@/composables/toast'
import { copyText } from '@/utils/clipboard'
import { formatGb, formatUptime, myActions, NETWORK_STATE, STATUS } from '../utils/format'
import DesktopScreen from './DesktopScreen.vue'
import StatusBadge from './StatusBadge.vue'

const props = defineProps<{ desktop: MyDesktop; now: number }>()

const can = computed(() => myActions(props.desktop.status))
/** 桌面只允许在本机打开，而现在用的是另一台设备 */
const unreachable = computed(() => can.value.open && props.desktop.endpoint !== null && !desktopAddress(props.desktop.endpoint, window.location.hostname).reachable)
const note = computed(() => {
  const { status, step, problem, pendingRestart } = props.desktop
  if (status === 'starting') return { tone: 'busy', text: `${step ?? '正在启动'}。第一次启动可能要几分钟` }
  if (status === 'backing_up' || status === 'restoring') return { tone: 'busy', text: '管理员正在维护这台桌面，完成后就能使用' }
  if (STATUS[status].busy) return { tone: 'busy', text: step ?? STATUS[status].label }
  if (problem) return { tone: 'danger', text: problem }
  if (unreachable.value) return { tone: 'info', text: props.desktop.network ? '从这台设备打开时，请使用下面的虚拟网络' : MY_LOCAL_ONLY }
  if (pendingRestart) return { tone: 'info', text: '管理员更新了设置，方便时重启一次就会生效' }
  return null
})
async function copy(text: string, label: string) {
  if (await copyText(text)) pushToast(`${label}已复制`)
  else pushToast('浏览器不允许复制，请手动选择', 'danger')
}
const submit = (action: 'start' | 'stop' | 'restart') => operate(props.desktop, action, myDesktopApi.operate)
</script>

<template>
  <article class="my-card m-surface" :aria-label="desktop.name">
    <DesktopScreen :id="desktop.id" :running="desktop.status === 'running'" :source="myDesktopApi.screen">
      <div class="desk-overlay">
        <StatusBadge :status="desktop.status" />
        <span v-if="desktop.status === 'running' && desktop.startedAt" class="desk-uptime tnum">已运行 {{ formatUptime(desktop.startedAt, now) }}</span>
      </div>
    </DesktopScreen>

    <div class="my-body">
      <h2>{{ desktop.name }}</h2>

      <p v-if="note" :class="['desk-note', `is-${note.tone}`]" role="status">
        <span v-if="note.tone === 'busy'" class="spinner" aria-hidden="true" />
        <Icon v-else :name="note.tone === 'danger' ? 'alert' : 'info'" :size="14" />
        <span>{{ note.text }}</span>
      </p>

      <div v-if="desktop.usage" class="desk-meters">
        <span>CPU</span><i><b :style="{ transform: `scaleX(${desktop.usage.cpuPercent / 100})` }" /></i><em class="tnum">{{ desktop.usage.cpuPercent.toFixed(0) }}%</em>
        <span>内存</span><i class="is-lime"><b :style="{ transform: `scaleX(${desktop.usage.memoryBytes / (desktop.usage.memoryLimitBytes || 1)})` }" /></i><em class="tnum">{{ formatGb(desktop.usage.memoryBytes) }} / {{ formatGb(desktop.usage.memoryLimitBytes) }} GB</em>
      </div>

      <section v-if="desktop.network" class="my-network" aria-label="虚拟网络">
        <p><Icon name="globe" :size="14" /><span>不在同一个局域网时，装上 ZeroTier 并加入这个网络，就能打开桌面。第一次加入可能要等管理员批准。</span></p>
        <div><span>网络 ID</span><code>{{ desktop.network.id }}</code><Button variant="text" size="sm" icon="copy" @click="copy(desktop.network.id, '网络 ID')">复制</Button></div>
        <div>
          <span>地址</span><code>{{ networkAddress(desktop.network) }}</code>
          <Button v-if="can.open && desktop.network.state === 'connected'" variant="text" size="sm" icon="external" @click="openOverNetwork(desktop.id, desktop.network, myDesktopApi.connection)">打开</Button>
          <em v-else>{{ NETWORK_STATE[desktop.network.state] }}</em>
        </div>
      </section>

      <div class="my-actions">
        <Button v-if="can.open" variant="primary" icon="external" :disabled="unreachable" @click="openMyDesktop(desktop)">打开桌面</Button>
        <Button v-else-if="can.start && desktop.status !== 'error'" variant="primary" icon="play" :loading="isSubmitting(desktop.id)" @click="submit('start')">启动</Button>
        <Button v-if="can.restart" :variant="desktop.status === 'error' ? 'primary' : 'secondary'" icon="refresh" :disabled="isSubmitting(desktop.id)" @click="submit('restart')">重启</Button>
        <Button v-if="can.stop" :variant="desktop.status === 'starting' ? 'secondary' : 'ghost'" icon="stop" :disabled="isSubmitting(desktop.id)" @click="submit('stop')">{{ desktop.status === 'starting' ? '取消启动' : '停止' }}</Button>
      </div>
    </div>
  </article>
</template>
