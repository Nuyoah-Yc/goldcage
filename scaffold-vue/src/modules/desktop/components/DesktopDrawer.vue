<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button, Drawer, Segmented, Switch } from '@/components/ui'
import { PermissionButton } from '@/components/business'
import { hasPermission } from '@/directives/permission'
import { pushToast, toastError } from '@/composables/toast'
import { copyText } from '@/utils/clipboard'
import { desktopApi, type ContainerView, type DesktopConnection, type DesktopRow, type DesktopStatus, type NetworkCheck, type RuntimeView } from '../api'
import type { UsageHistory } from '../runtime'
import { openDesktop, openOverNetwork, operate } from '../actions'
import { desktopAddress, networkAddress } from '../utils/address'
import { allowedActions, formatGb, formatRate, formatUptime, NETWORK_STATE, proxyText, readableLogs, STATUS, userNames } from '../utils/format'
import DesktopBackups from './DesktopBackups.vue'
import DesktopScreen from './DesktopScreen.vue'
import DesktopSubscription from './DesktopSubscription.vue'
import LiveTrace from './LiveTrace.vue'
import StatusBadge from './StatusBadge.vue'

const props = defineProps<{ row: DesktopRow | null; runtime: RuntimeView | null; history?: UsageHistory; now: number }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'edit'): void; (e: 'changed'): void }>()

type Tab = 'state' | 'config' | 'backup' | 'log'
const tab = ref<Tab>('state')
const tabs = computed(() => [
  { label: '运行状态', value: 'state' as Tab },
  { label: '配置', value: 'config' as Tab },
  ...(hasPermission('desktop:instance:backup') ? [{ label: '备份', value: 'backup' as Tab }] : []),
  ...(hasPermission('desktop:instance:log') ? [{ label: '日志', value: 'log' as Tab }] : []),
])

/** 关闭动画期间保留内容 */
const shown = ref<DesktopRow | null>(null)
watch(() => props.row, (row, old) => {
  if (row) shown.value = row
  if (row?.id === old?.id) return
  connection.value = null
  revealed.value = false
  network.value = null
  logs.value = ''
  target.value = 'desktop'
  if (row) tab.value = 'state'
})

const status = computed<DesktopStatus>(() => props.runtime?.status ?? 'unknown')
const can = computed(() => allowedActions(status.value))
const usage = computed(() => props.runtime?.usage ?? null)

/* ── 登录信息：点击后才向后端获取 ── */
const connection = ref<DesktopConnection | null>(null)
const revealed = ref(false)
const address = computed(() => {
  const endpoint = props.runtime?.endpoint ?? connection.value?.endpoint
  return endpoint ? desktopAddress(endpoint, window.location.hostname) : null
})

async function reveal() {
  if (!shown.value) return
  try {
    connection.value = await desktopApi.connection(shown.value.id)
    revealed.value = true
  } catch (error) {
    toastError(error, '登录信息获取失败')
  }
}

async function copy(text: string, label: string) {
  if (await copyText(text)) pushToast(`${label}已复制`)
  else pushToast('浏览器不允许复制，请手动选择', 'danger')
}

/* ── 网络检测 ── */
const network = ref<NetworkCheck | null>(null)
const checking = ref(false)
async function checkNetwork() {
  if (!shown.value) return
  checking.value = true
  try {
    network.value = await desktopApi.checkNetwork(shown.value.id)
  } catch (error) {
    toastError(error, '网络检测失败')
  } finally {
    checking.value = false
  }
}

/* ── 日志：打开时每 3 秒刷新，停在底部时自动跟随 ── */
type LogTarget = 'desktop' | 'gateway' | 'network'
const logTargets = computed(() => [
  { label: '桌面', value: 'desktop' as LogTarget },
  { label: '网关', value: 'gateway' as LogTarget },
  ...(shown.value?.networkId ? [{ label: '虚拟网络', value: 'network' as LogTarget }] : []),
])
const target = ref<LogTarget>('desktop')
const logs = ref('')
const follow = ref(true)
const logBox = ref<HTMLElement | null>(null)
let logTimer = 0
let logId = 0

async function loadLogs() {
  window.clearTimeout(logTimer)
  if (tab.value !== 'log' || !props.row) return
  const current = ++logId
  try {
    const text = readableLogs(await desktopApi.logs(props.row.id, target.value))
    if (current !== logId) return
    logs.value = text
    if (follow.value) nextTick(() => logBox.value?.scrollTo({ top: logBox.value.scrollHeight }))
  } catch (error) {
    if (current !== logId) return
    follow.value = false
    toastError(error, '日志加载失败')
  }
  if (follow.value) logTimer = window.setTimeout(loadLogs, 3000)
}
watch([tab, target, () => props.row?.id], () => { logs.value = ''; loadLogs() })
watch(follow, (on) => { if (on) loadLogs(); else window.clearTimeout(logTimer) })
onBeforeUnmount(() => { logId += 1; window.clearTimeout(logTimer) })

const HEALTH: Record<string, string> = { healthy: '就绪', starting: '启动中', unhealthy: '无响应' }
const STATE: Record<string, string> = { running: '运行中', exited: '已停止', created: '未启动', restarting: '反复重启', paused: '已暂停', dead: '已失效' }
const describe = (item: ContainerView | null | undefined) =>
  (item ? [STATE[item.state] ?? item.state, item.health && item.state === 'running' && HEALTH[item.health]].filter(Boolean).join(' · ') : '未创建')

const proxyDetail = (row: DesktopRow) => {
  if (row.proxyType === 'direct') return '直连，不使用代理'
  if (row.proxyType === 'subscription') return `${proxyText(row)}（${row.subscriptionHost}）`
  return `${row.proxyType}://${row.proxyUsername ? `${row.proxyUsername}@` : ''}${proxyText(row)}`
}
const config = computed(() => {
  const row = shown.value
  if (!row) return []
  return [
    { label: '使用人', value: userNames(row.users) || '没有分配', wide: true },
    { label: '桌面镜像', value: props.runtime?.desktop?.image ?? '启动时使用统一的桌面镜像' },
    { label: '主机名', value: row.hostname },
    { label: '时区', value: row.timezone },
    { label: '内存 / CPU 上限', value: `${row.memoryMb / 1024} GB / ${row.cpuLimit ? `${row.cpuLimit} 核` : '不限制'}` },
    { label: '访问范围', value: row.lanAccess ? '局域网' : '仅本机' },
    { label: '虚拟网络', value: row.networkId ? `${row.networkIp}\n网络 ID ${row.networkId}` : '没有加入' },
    { label: '上网方式', value: proxyDetail(row) },
    { label: '访问宿主机', value: row.hostAccess ? '允许' : '已隔离' },
    { label: '显示缩放', value: `${row.scale} 倍` },
    { label: '设备转发', value: [row.microphone && '麦克风', row.webcam && '摄像头'].filter(Boolean).join('、') || '关闭' },
    { label: '硬件配置标识', value: row.hardwareKey || '默认', wide: true },
    { label: '数据卷', value: row.dataVolume, wide: true },
    ...(row.importSources ? [{ label: '重启后合并进数据卷的旧目录', value: row.importSources.replace(/=/g, ' ← '), wide: true }] : []),
    ...(row.composeProject ? [{ label: '来源', value: `由 Compose 项目 ${row.composeProject} 接入，按新配置重启后转为由数据库管理`, wide: true }] : []),
    ...(row.remark ? [{ label: '备注', value: row.remark, wide: true }] : []),
    { label: '创建', value: `${row.createBy} · ${row.createTime}` },
    { label: '最近修改', value: row.updateTime },
  ]
})
</script>

<template>
  <Drawer :open="Boolean(row)" :title="shown?.name" :sub="shown?.hostname" :width="680" @close="emit('close')">
    <template v-if="shown">
      <div class="drawer-toolbar">
        <Segmented v-model="tab" label="详情内容" :options="tabs" />
        <StatusBadge :status="status" />
      </div>

      <div v-if="tab === 'state'" class="stack">
        <DesktopScreen :id="shown.id" :key="shown.id" class="is-large" :running="status === 'running'" :interval="3000" />

        <p v-if="STATUS[status].busy" class="desk-note is-busy" role="status"><span class="spinner" aria-hidden="true" /><span>{{ runtime?.step }}</span></p>
        <p v-else-if="runtime?.error || status === 'error'" class="desk-note is-danger"><Icon name="alert" :size="14" /><span>{{ runtime?.error || runtime?.step }}</span></p>
        <p v-else-if="runtime?.warning" class="desk-note is-danger"><Icon name="alert" :size="14" /><span>{{ runtime.warning }}</span></p>
        <p v-if="status === 'running' && (runtime?.pendingRestart || runtime?.imageOutdated)" class="desk-note is-info">
          <Icon name="info" :size="14" />
          <span>{{ runtime.pendingRestart ? '配置已修改，重启桌面后生效。' : '镜像已更新，重启桌面后使用新版本。' }}</span>
        </p>

        <div v-if="usage" class="desk-traces is-wide">
          <LiveTrace :label="`CPU · ${usage.cpuCores.toFixed(2)} 核`" :value="`${usage.cpuPercent.toFixed(1)}%`" :values="history?.cpu ?? []" :max="100" />
          <LiveTrace label="内存" :value="`${formatGb(usage.memoryBytes)} / ${formatGb(usage.memoryLimitBytes)} GB`" :values="history?.memory ?? []" :max="100" tone="lime" />
          <LiveTrace label="网络" :value="`↓ ${formatRate(usage.rxRate)}  ↑ ${formatRate(usage.txRate)}`" :values="history?.rx ?? []" :secondary="history?.tx ?? []" />
        </div>

        <DesktopSubscription v-if="status === 'running' && runtime?.proxy && shown.proxyType === 'subscription'" :key="shown.id" :row="shown" @changed="emit('changed')" />

        <div class="kv-grid">
          <div class="kv"><div class="kv-label">桌面容器</div><div class="kv-value">{{ describe(runtime?.desktop) }}</div></div>
          <div class="kv"><div class="kv-label">网关容器</div><div class="kv-value">{{ describe(runtime?.gateway) }}</div></div>
          <div v-if="runtime?.proxy" class="kv"><div class="kv-label">订阅代理容器</div><div class="kv-value">{{ describe(runtime.proxy) }}</div></div>
          <div class="kv"><div class="kv-label">已运行</div><div class="kv-value tnum">{{ formatUptime(runtime?.startedAt ?? null, now) || '—' }}</div></div>
          <div :class="['kv', runtime?.proxy && 'span-2']">
            <div class="kv-label">桌面上网</div>
            <div class="kv-value desk-inline">
              <span v-if="network" :class="network.online ? 'is-good' : 'is-bad'">{{ network.online ? `正常 · ${network.latencyMs} ms` : '无法上网' }}</span>
              <PermissionButton v-if="status === 'running'" perm="desktop:instance:operate" variant="text" size="sm" :loading="checking" @click="checkNetwork">{{ network ? '重新检测' : '检测' }}</PermissionButton>
              <span v-else-if="!network">—</span>
            </div>
            <div v-if="network?.detail" class="cell-sub">{{ network.detail }}</div>
          </div>
          <div v-if="runtime?.network" class="kv span-2">
            <div class="kv-label">虚拟网络</div>
            <div class="kv-value desk-inline">
              <span :class="{ 'is-good': runtime.network.state === 'connected', 'is-bad': runtime.network.state === 'failed' }">{{ NETWORK_STATE[runtime.network.state] }}</span>
              <span class="desk-inline">
                <Button variant="text" size="sm" icon="copy" @click="copy(networkAddress(runtime.network), '地址')">复制地址</Button>
                <PermissionButton v-if="can.open && runtime.network.state === 'connected'" perm="desktop:instance:connect" variant="text" size="sm" icon="external" @click="openOverNetwork(shown.id, runtime.network, desktopApi.connection)">打开</PermissionButton>
              </span>
            </div>
            <div class="cell-sub">{{ runtime.network.state === 'failed' ? '请确认网络没有被删除，并且这台电脑能连上 ZeroTier 的服务器。桌面的其他功能不受影响。' : networkAddress(runtime.network) }}</div>
          </div>
          <div v-if="hasPermission('desktop:instance:connect')" class="kv span-2">
            <div class="kv-label">登录信息</div>
            <div v-if="revealed && connection" class="desk-login">
              <span>地址</span><code>{{ address?.url }}</code><Button variant="text" size="sm" icon="copy" @click="copy(address?.url ?? '', '地址')">复制</Button>
              <span>账号</span><code>{{ connection.loginUser }}</code><Button variant="text" size="sm" icon="copy" @click="copy(connection.loginUser, '账号')">复制</Button>
              <span>密码</span><code>{{ connection.loginPassword }}</code><Button variant="text" size="sm" icon="copy" @click="copy(connection.loginPassword, '密码')">复制</Button>
            </div>
            <div v-else class="desk-inline"><span class="soft">查看会记录到操作日志</span><Button variant="text" size="sm" icon="eye" @click="reveal">显示</Button></div>
          </div>
        </div>
      </div>

      <div v-else-if="tab === 'config'" class="kv-grid">
        <div v-for="item in config" :key="item.label" :class="['kv', item.wide && 'span-2']">
          <div class="kv-label">{{ item.label }}</div>
          <div class="kv-value is-pre">{{ item.value }}</div>
        </div>
      </div>

      <DesktopBackups v-else-if="tab === 'backup'" :key="shown.id" :row="shown" :runtime="runtime" />

      <div v-else class="stack">
        <div class="desk-logbar">
          <Segmented v-model="target" label="日志来源" :options="logTargets" />
          <Switch v-model="follow" label="自动刷新" />
        </div>
        <pre ref="logBox" class="code-block desk-logs" tabindex="0">{{ logs || '暂无日志' }}</pre>
      </div>
    </template>

    <template #footer>
      <PermissionButton perm="desktop:instance:edit" variant="ghost" icon="edit" @click="emit('edit')">编辑</PermissionButton>
      <PermissionButton v-if="shown && can.stop" perm="desktop:instance:operate" icon="stop" @click="operate(shown, 'stop')">停止</PermissionButton>
      <PermissionButton v-if="shown && can.restart" perm="desktop:instance:operate" icon="refresh" @click="operate(shown, 'restart')">重启</PermissionButton>
      <PermissionButton v-if="shown && can.start" perm="desktop:instance:operate" variant="primary" icon="play" @click="operate(shown, 'start')">启动</PermissionButton>
      <PermissionButton v-if="shown && can.open" perm="desktop:instance:connect" variant="primary" icon="external" @click="openDesktop(shown, runtime)">打开桌面</PermissionButton>
    </template>
  </Drawer>
</template>
