<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import { EmptyState, Field, Metric, SectionLabel, Segmented, Select, TextInput, type Column } from '@/components/ui'
import { ListPage, PermissionButton } from '@/components/business'
import { hasPermission } from '@/directives/permission'
import { useListPage } from '@/composables/list'
import { useViewMode } from '@/composables/view'
import { toastError } from '@/composables/toast'
import { createLatest } from '@/utils/latest'
import { fetchAllPages } from '@/utils/pages'
import { desktopApi, type AdoptionCandidate, type DesktopAction, type DesktopRow, type DesktopStatus } from '../../api'
import { useDesktopRuntime } from '../../runtime'
import { isSubmitting, openDesktop, operate, operateAll } from '../../actions'
import { allowedActions, formatGb, formatUptime, proxyText, STATUS, userNames } from '../../utils/format'
import AdoptDialog from '../../components/AdoptDialog.vue'
import DesktopCard from '../../components/DesktopCard.vue'
import DesktopDrawer from '../../components/DesktopDrawer.vue'
import DesktopForm from '../../components/DesktopForm.vue'
import RemoveDialog from '../../components/RemoveDialog.vue'
import StatusBadge from '../../components/StatusBadge.vue'
import '../../desktop.css'

/* ── 数据：配置来自列表接口，状态来自实时推送 ── */
const live = useDesktopRuntime()
const { link, engine, runtimes, histories, ready, totals } = live
const runtimeOf = (row: DesktopRow) => (ready.value ? runtimes.value.get(row.id) ?? null : row.runtime)
const statusOf = (row: DesktopRow): DesktopStatus => runtimeOf(row)?.status ?? 'unknown'

const list = useListPage<DesktopRow, { keyword: string; status: string }>({
  query: { keyword: '', status: '' },
  fetch: desktopApi.list,
  exporter: desktopApi.export,
  exportName: '远程桌面.xlsx',
})
const columns: Column[] = [
  { key: 'name', title: '桌面', minWidth: 190, sortable: true },
  { key: 'status', title: '状态', minWidth: 170 },
  { key: 'usage', title: '资源占用', width: 190 },
  { key: 'users', title: '使用人', minWidth: 130 },
  { key: 'scope', title: '访问范围', width: 110 },
  { key: 'proxy', title: '上网方式', minWidth: 170 },
  { key: 'uptime', title: '已运行', width: 120 },
  { key: 'createTime', title: '创建时间', width: 150, sortable: true },
  { key: 'actions', title: '操作', width: 190, className: 'col-actions' },
]
const STATUS_OPTIONS = [{ label: '全部状态', value: '' }, ...Object.entries(STATUS).filter(([key]) => key !== 'unknown').map(([value, meta]) => ({ label: meta.label, value }))]

/* ── 卡片视图：全部桌面一屏对照 ── */
const view = useViewMode('desktop', 'card', ['card', 'table'] as const)
const VIEWS = [{ label: '卡片', value: 'card' as const }, { label: '表格', value: 'table' as const }]
const cards = shallowRef<DesktopRow[]>([])
const cardsLoaded = ref(false)
const keyword = ref('')
const group = ref<'all' | 'running' | 'idle' | 'error'>('all')
const groups = computed(() => [
  { label: `全部 ${cards.value.length}`, value: 'all' as const },
  { label: `运行中 ${countOf('running')}`, value: 'running' as const },
  { label: `未运行 ${countOf('idle')}`, value: 'idle' as const },
  { label: `异常 ${countOf('error')}`, value: 'error' as const },
])
function groupOf(row: DesktopRow) {
  const runtime = runtimeOf(row)
  if (runtime?.status === 'error' || (runtime?.error && !STATUS[runtime.status].busy)) return 'error'
  return runtime?.status === 'running' || runtime?.status === 'starting' ? 'running' : 'idle'
}
const countOf = (key: string) => cards.value.filter(row => groupOf(row) === key).length
const visibleCards = computed(() => {
  const key = keyword.value.trim().toLowerCase()
  return cards.value.filter(row => (group.value === 'all' || groupOf(row) === group.value)
    && (!key || [row.name, row.hostname, row.remark ?? '', userNames(row.users)].some(text => text.toLowerCase().includes(key))))
})

const latestCards = createLatest()
async function loadCards() {
  const isLatest = latestCards()
  try {
    const rows = await fetchAllPages(desktopApi.list)
    if (!isLatest()) return
    cards.value = rows
    cardsLoaded.value = true
  } catch (error) {
    if (isLatest()) toastError(error, '桌面列表加载失败')
  }
}
async function reload() {
  await Promise.all([loadCards(), list.load(), loadCandidates()])
}

/* 别人新增、删除了桌面，或自己提交的删除已在后台完成：推送里的桌面与列表不一致时重新加载 */
const signature = computed(() => [...runtimes.value.keys()].sort((a, b) => a - b).join(','))
watch(signature, () => {
  if (ready.value && cardsLoaded.value && signature.value !== cards.value.map(row => row.id).sort((a, b) => a - b).join(',')) reload()
})

/* ── 运行时长每 10 秒走一次 ── */
const now = ref(Date.now())
let clock = 0
onMounted(() => {
  clock = window.setInterval(() => { now.value = Date.now() }, 10_000)
  loadCards()
  loadCandidates()
  loadNotice()
})
onBeforeUnmount(() => window.clearInterval(clock))
watch(runtimes, () => { now.value = Date.now() })

/* ── 提醒 ── */
const defaultPassword = ref(false)
async function loadNotice() {
  try { defaultPassword.value = (await desktopApi.notice()).defaultPassword } catch { /* 提醒加载失败不影响使用 */ }
}

/* ── 接入已有桌面 ── */
const candidates = ref<AdoptionCandidate[]>([])
const adopting = ref(false)
async function loadCandidates() {
  if (!hasPermission('desktop:instance:adopt')) return
  try { candidates.value = await desktopApi.candidates() } catch { candidates.value = [] }
}

/* ── 新增、编辑、详情、删除 ── */
const formOpen = ref(false)
const editing = ref<DesktopRow | null>(null)
const removing = ref<DesktopRow | null>(null)
const detailId = ref<number | null>(null)
const detail = computed(() => [...cards.value, ...list.rows.value].find(row => row.id === detailId.value) ?? null)

function openForm(row: DesktopRow | null) {
  editing.value = row
  formOpen.value = true
}

function batch(ids: (string | number)[], action: DesktopAction) {
  operateAll(list.rows.value.filter(row => ids.includes(row.id) && allowedActions(statusOf(row))[action]), action)
}

const LINK_TEXT = { live: '实时', connecting: '连接中', offline: '已断开，正在重连' }
const usageText = (row: DesktopRow) => runtimeOf(row)?.usage ?? null
</script>

<template>
  <ListPage
    title="远程桌面管理"
    desc="创建和管理相互隔离的远程桌面。配置保存在数据库，状态与 Docker 实时同步。"
    table-title="桌面列表"
    :list="list"
    :columns="columns"
    :alt-view="view === 'card'"
    :min-width="1370"
    selectable
  >
    <template #actions>
      <Segmented v-model="view" label="视图" :options="VIEWS" />
      <PermissionButton v-if="candidates.length" perm="desktop:instance:adopt" icon="link" @click="adopting = true">接入已有桌面 {{ candidates.length }}</PermissionButton>
      <PermissionButton perm="desktop:instance:add" variant="primary" icon="plus" @click="openForm(null)">新增桌面</PermissionButton>
    </template>

    <template #before>
      <p v-if="engine && !engine.available" class="desk-banner is-danger reveal" role="alert">
        <Icon name="alert" :size="16" /><span>{{ engine.message }}。桌面配置仍可查看和修改，恢复后会自动更新状态。</span>
      </p>
      <p v-if="defaultPassword" class="desk-banner reveal">
        <Icon name="shield" :size="16" /><span>管理员还在使用默认密码。能登录这里的人可以控制本机的 Docker，请点击右上角头像修改密码。</span>
      </p>
      <section class="band reveal">
        <div class="band-head">
          <SectionLabel title="概览" />
          <span class="band-tools">
            <span v-if="engine?.available" class="bento-meta">Docker {{ engine.version }} · {{ engine.cpus }} 核 · {{ formatGb(engine.memoryBytes ?? 0) }} GB</span>
            <span :class="['desk-link', `is-${link}`]" role="status">{{ LINK_TEXT[link] }}</span>
          </span>
        </div>
        <div class="readout-strip">
          <Metric label="桌面" :value="ready ? totals.count : null" unit="台" />
          <Metric label="运行中" :value="ready ? totals.running : null" unit="台" />
          <Metric label="异常" :value="ready ? totals.error : null" unit="台" :class="{ 'is-alert': totals.error }" />
          <Metric label="CPU 占用" :value="ready ? totals.cpuCores : null" :decimals="1" unit="核" />
          <Metric label="内存占用" :value="ready ? totals.memoryBytes / 1024 ** 3 : null" :decimals="1" unit="GB" />
        </div>
      </section>
    </template>

    <template #alt>
      <div v-if="cards.length" class="board-toolbar">
        <Segmented v-model="group" label="按状态筛选" :options="groups" />
        <span class="spacer" />
        <TextInput v-model="keyword" icon="search" placeholder="名称 / 使用人 / 备注" clearable />
      </div>
      <div v-if="visibleCards.length" class="desk-grid">
        <DesktopCard
          v-for="row in visibleCards"
          :key="row.id"
          :row="row"
          :runtime="runtimeOf(row)"
          :history="histories.get(row.id)"
          :now="now"
          @detail="detailId = row.id"
          @edit="openForm(row)"
          @remove="removing = row"
        />
      </div>
      <div v-else-if="cardsLoaded" class="panel m-surface">
        <EmptyState v-if="cards.length" title="没有符合条件的桌面" />
        <EmptyState v-else icon="monitor" title="还没有远程桌面" :desc="candidates.length ? '发现已有的桌面，可以直接接入，也可以新建一台。' : '新建一台桌面，几分钟后就能在浏览器里使用。'">
          <div class="desk-empty-actions">
            <PermissionButton v-if="candidates.length" perm="desktop:instance:adopt" icon="link" @click="adopting = true">接入已有桌面</PermissionButton>
            <PermissionButton perm="desktop:instance:add" variant="primary" icon="plus" @click="openForm(null)">新增桌面</PermissionButton>
          </div>
        </EmptyState>
      </div>
      <div v-else class="desk-grid" aria-busy="true"><span v-for="i in 3" :key="i" class="skeleton desk-skeleton" /></div>
    </template>

    <template #search>
      <Field label="关键词" wide>
        <TextInput v-model="list.query.keyword" icon="search" placeholder="名称 / 主机名 / 备注" clearable @enter="list.search()" />
      </Field>
      <Field label="状态" group>
        <Select v-model="list.query.status" :options="STATUS_OPTIONS" />
      </Field>
    </template>

    <template #batch="{ ids }">
      <PermissionButton perm="desktop:instance:operate" variant="text" size="sm" @click="batch(ids, 'start')">启动</PermissionButton>
      <PermissionButton perm="desktop:instance:operate" variant="text" size="sm" @click="batch(ids, 'restart')">重启</PermissionButton>
      <PermissionButton perm="desktop:instance:operate" variant="text" size="sm" danger @click="batch(ids, 'stop')">停止</PermissionButton>
    </template>

    <template #cell-name="{ row }">
      <button type="button" class="link-btn" @click="detailId = row.id">{{ row.name }}</button>
      <div class="cell-sub">{{ row.hostname }}</div>
    </template>
    <template #cell-status="{ row }">
      <StatusBadge :status="statusOf(row)" />
      <div v-if="runtimeOf(row)?.step || runtimeOf(row)?.error" class="cell-sub desk-ellipsis" :title="runtimeOf(row)?.step || runtimeOf(row)?.error || ''">{{ runtimeOf(row)?.step || runtimeOf(row)?.error }}</div>
      <div v-else-if="statusOf(row) === 'running' && runtimeOf(row)?.pendingRestart" class="cell-sub">重启后应用新配置</div>
    </template>
    <template #cell-usage="{ row }">
      <div v-if="usageText(row)" class="desk-meters">
        <span>CPU</span><i><b :style="{ transform: `scaleX(${usageText(row)!.cpuPercent / 100})` }" /></i><em class="tnum">{{ usageText(row)!.cpuPercent.toFixed(0) }}%</em>
        <span>内存</span><i class="is-lime"><b :style="{ transform: `scaleX(${usageText(row)!.memoryBytes / (usageText(row)!.memoryLimitBytes || 1)})` }" /></i><em class="tnum">{{ formatGb(usageText(row)!.memoryBytes) }}G</em>
      </div>
      <span v-else class="muted">—</span>
    </template>
    <template #cell-users="{ row }"><span class="muted">{{ userNames(row.users) || '—' }}</span></template>
    <template #cell-scope="{ row }"><span class="muted">{{ row.lanAccess ? '局域网' : '仅本机' }}</span></template>
    <template #cell-proxy="{ row }"><span class="muted">{{ proxyText(row) }}</span></template>
    <template #cell-uptime="{ row }"><span class="tnum soft">{{ formatUptime(runtimeOf(row)?.startedAt ?? null, now) || '—' }}</span></template>
    <template #cell-createTime="{ row }"><span class="tnum soft">{{ row.createTime }}</span></template>
    <template #cell-actions="{ row }">
      <div class="row-actions">
        <PermissionButton v-if="allowedActions(statusOf(row)).open" perm="desktop:instance:connect" icon-only icon="external" label="打开桌面" @click="openDesktop(row, runtimeOf(row))" />
        <PermissionButton v-if="allowedActions(statusOf(row)).start" perm="desktop:instance:operate" icon-only icon="play" label="启动" :disabled="isSubmitting(row.id)" @click="operate(row, 'start')" />
        <PermissionButton v-if="allowedActions(statusOf(row)).stop" perm="desktop:instance:operate" icon-only icon="stop" label="停止" :disabled="isSubmitting(row.id)" @click="operate(row, 'stop')" />
        <PermissionButton v-if="allowedActions(statusOf(row)).restart" perm="desktop:instance:operate" icon-only icon="refresh" label="重启" :disabled="isSubmitting(row.id)" @click="operate(row, 'restart')" />
        <PermissionButton perm="desktop:instance:edit" icon-only icon="edit" label="编辑" @click="openForm(row)" />
        <PermissionButton v-if="allowedActions(statusOf(row)).remove" perm="desktop:instance:remove" icon-only icon="trash" label="删除" danger @click="removing = row" />
      </div>
    </template>

    <DesktopDrawer :row="detail" :runtime="detail ? runtimeOf(detail) : null" :history="detail ? histories.get(detail.id) : undefined" :now="now" @close="detailId = null" @edit="openForm(detail)" @changed="reload" />
    <DesktopForm :open="formOpen" :row="editing" :running="editing ? statusOf(editing) === 'running' : false" :applied="editing ? !runtimeOf(editing)?.pendingRestart : false" @close="formOpen = false" @saved="reload" />
    <RemoveDialog :row="removing" @close="removing = null" @submitted="detailId = null" />
    <AdoptDialog :open="adopting" :candidates="candidates" @close="adopting = false" @adopted="reload" />
  </ListPage>
</template>
