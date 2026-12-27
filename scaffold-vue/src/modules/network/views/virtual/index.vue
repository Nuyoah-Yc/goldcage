<script setup lang="ts">
import { computed, onMounted, ref, shallowRef } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button, EmptyState, Field, Select, Tag, TextInput, type Column } from '@/components/ui'
import { ListPage, PermissionButton } from '@/components/business'
import { useListPage } from '@/composables/list'
import { confirm } from '@/composables/confirm'
import { pushToast, toastError } from '@/composables/toast'
import { copyText } from '@/utils/clipboard'
import { networkApi, type DeviceRow, type NetworkOverview, type NetworkRow } from '../../api'
import { DOWNLOAD_URL, networkSummary } from '../../utils/format'
import DeviceForm from '../../components/DeviceForm.vue'
import NetworkForm from '../../components/NetworkForm.vue'
import '../../network.css'

/* ── 左侧是网络，右侧是所选网络里的设备；两边一起刷新，等待批准的数量才不会对不上 ── */
const overview = shallowRef<NetworkOverview | null>(null)
const networks = computed(() => overview.value?.networks ?? [])
const service = computed(() => overview.value?.service ?? null)
const selectedId = ref('')
const selected = computed(() => networks.value.find(item => item.id === selectedId.value) ?? null)

async function loadOverview() {
  overview.value = await networkApi.overview()
  if (!selected.value) selectedId.value = networks.value[0]?.id ?? ''
}

const list = useListPage<DeviceRow, { keyword: string; state: string }>({
  query: { keyword: '', state: '' },
  fetch: async (params) => {
    await loadOverview()
    if (!selected.value) return { rows: [], total: 0, pageNum: 1, pageSize: 10 }
    return networkApi.devices(selected.value.id, params)
  },
  immediate: false,
})
onMounted(list.load)

function select(id: string) {
  if (id === selectedId.value) return
  selectedId.value = id
  list.reset()
}

const columns: Column[] = [
  { key: 'name', title: '设备', minWidth: 170 },
  { key: 'state', title: '状态', width: 110 },
  { key: 'ip', title: '虚拟网络地址', width: 130 },
  { key: 'online', title: '连接', minWidth: 130 },
  { key: 'createdAt', title: '首次加入', width: 150 },
  { key: 'actions', title: '操作', width: 150, className: 'col-actions' },
]
const STATES = [{ label: '全部状态', value: '' }, { label: '等待批准', value: 'pending' }, { label: '已批准', value: 'approved' }]

/* ── 网络 ── */
const networkForm = ref(false)
const editing = ref<NetworkRow | null>(null)
function openNetwork(row: NetworkRow | null) {
  editing.value = row
  networkForm.value = true
}
function onNetworkSaved(id: string) {
  selectedId.value = id
  // 保存期间列表里还没有它，先取回来再选中
  networkApi.overview().then((data) => { overview.value = data }).catch(() => { /* 下面的刷新会给出提示 */ }).finally(list.load)
}
async function removeNetwork(row: NetworkRow) {
  const devices = row.devices + row.pending
  const ok = await confirm({
    title: '删除网络',
    message: `确认删除「${row.name}」吗？${devices ? `其中 ${devices} 台设备会失去连接，` : ''}网络 ID 作废，不能恢复。`,
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    await networkApi.remove(row.id)
    pushToast('网络已删除')
  } catch (error) {
    toastError(error, '删除失败')
  }
  await list.reset()
}
async function copyId(row: NetworkRow) {
  if (await copyText(row.id)) pushToast('网络 ID 已复制')
  else pushToast('浏览器不允许复制，请手动选择', 'danger')
}

/* ── 设备 ── */
const deviceForm = ref(false)
const device = ref<DeviceRow | null>(null)
function openDevice(row: DeviceRow | null) {
  device.value = row
  deviceForm.value = true
}
const deviceName = (row: DeviceRow) => row.name || row.id
async function changeDevice(row: DeviceRow, title: string, message: string, action: (network: string) => Promise<void>, done: string) {
  const network = selected.value
  if (!network || !await confirm({ title, message, confirmText: title.slice(0, 2), danger: true })) return
  try {
    await action(network.id)
    pushToast(done)
  } catch (error) {
    toastError(error, `${title}失败`)
  }
  await list.load()
}
const block = (row: DeviceRow) => changeDevice(row, '停用设备', `停用后「${deviceName(row)}」不能再连接这个网络里的桌面，可以重新批准。`,
  network => networkApi.saveDevice(network, row.id, { approved: false }), '设备已停用')
const removeDevice = (row: DeviceRow) => changeDevice(row, '移除设备', `确认移除「${deviceName(row)}」吗？如果它没有退出网络，会重新出现在等待批准里。`,
  network => networkApi.removeDevice(network, row.id), '设备已移除')
</script>

<template>
  <ListPage
    title="虚拟网络"
    desc="把自己的电脑、手机和远程桌面放进同一个虚拟网络，在任何地方都能直接打开桌面。"
    table-title="网络里的设备"
    :list="list"
    :columns="columns"
    :min-width="840"
    :alt-view="overview !== null && !networks.length"
  >
    <template #actions>
      <PermissionButton v-if="selected" perm="network:virtual:device" icon="plus" @click="openDevice(null)">添加设备</PermissionButton>
      <PermissionButton v-if="service?.available" perm="network:virtual:add" variant="primary" icon="plus" @click="openNetwork(null)">新增网络</PermissionButton>
    </template>

    <template #before>
      <p v-if="service?.available && !service.online" class="net-banner reveal" role="alert">
        <Icon name="alert" :size="16" /><span>虚拟网络服务连不上 ZeroTier 的公共服务器，新设备暂时加入不了。刚启动时需要等一会儿；一直这样时，请检查这台电脑的网络是否允许 UDP 出站。</span>
      </p>
      <section v-if="selected" class="band reveal">
        <div class="net-head">
          <div>
            <h2>{{ selected.name }}</h2>
            <p>{{ selected.subnet ?? '没有设置网段' }} · {{ selected.approval ? '新设备需要批准' : '新设备不需要批准' }}</p>
          </div>
          <div class="net-id">
            <span>网络 ID</span><code>{{ selected.id }}</code>
            <Button variant="text" size="sm" icon="copy" @click="copyId(selected)">复制</Button>
          </div>
          <div class="row-actions">
            <PermissionButton perm="network:virtual:edit" icon-only icon="edit" label="编辑网络" @click="openNetwork(selected)" />
            <PermissionButton perm="network:virtual:remove" icon-only icon="trash" label="删除网络" danger @click="removeNetwork(selected)" />
          </div>
        </div>
        <p class="net-guide">
          <Icon name="info" :size="14" />
          <span>在要使用桌面的设备上安装 <a :href="DOWNLOAD_URL" target="_blank" rel="noopener noreferrer">ZeroTier</a>，用上面的网络 ID 加入{{ selected.approval ? '，再回到这里刷新并批准' : '' }}。桌面在新增或编辑桌面时选择加入。</span>
        </p>
      </section>
    </template>

    <template #side>
      <nav class="net-list" aria-label="网络">
        <button v-for="item in networks" :key="item.id" type="button" :class="['net-item', { 'is-active': item.id === selectedId }]" :aria-current="item.id === selectedId" @click="select(item.id)">
          <span class="net-name">{{ item.name }}</span>
          <Tag v-if="item.pending" tone="danger">{{ item.pending }} 台待批准</Tag>
          <span class="net-sub">{{ networkSummary(item) }}</span>
        </button>
      </nav>
    </template>

    <template #alt>
      <div class="panel m-surface">
        <EmptyState v-if="!service?.available" icon="alert" title="虚拟网络服务不可用" :desc="`${service?.message ?? ''}。桌面的其他功能不受影响。`">
          <Button icon="refresh" style="margin-top: 14px" :loading="list.loading.value" @click="list.load()">重新检查</Button>
        </EmptyState>
        <EmptyState v-else icon="globe" title="还没有虚拟网络" desc="新建一个网络，之后创建桌面时会自动加入。">
          <PermissionButton perm="network:virtual:add" variant="primary" icon="plus" style="margin-top: 14px" @click="openNetwork(null)">新增网络</PermissionButton>
        </EmptyState>
      </div>
    </template>

    <template #search>
      <Field label="关键词" wide>
        <TextInput v-model="list.query.keyword" icon="search" placeholder="名称 / 设备 ID / 地址" clearable @enter="list.search()" />
      </Field>
      <Field label="状态" group><Select v-model="list.query.state" :options="STATES" /></Field>
    </template>

    <template #cell-name="{ row }">
      <span class="cell-title">{{ row.name || '未命名' }}</span> <Tag v-if="row.desktopId" tone="info">桌面</Tag>
      <div class="cell-sub net-mono">{{ row.id }}</div>
    </template>
    <template #cell-state="{ row }"><Tag :tone="row.approved ? 'ok' : 'danger'" dot>{{ row.approved ? '已批准' : '等待批准' }}</Tag></template>
    <template #cell-ip="{ row }"><span class="net-mono">{{ row.ip ?? (row.approved ? '连接后分配' : '—') }}</span></template>
    <template #cell-online="{ row }">
      <span :class="row.online ? undefined : 'muted'">{{ row.online ? '在线' : '离线' }}</span>
      <div v-if="row.online && row.source" class="cell-sub">来自 {{ row.source }}</div>
    </template>
    <template #cell-createdAt="{ row }"><span class="tnum soft">{{ row.createdAt }}</span></template>
    <template #cell-actions="{ row }">
      <span v-if="row.desktopId" class="cell-sub">在桌面设置里修改</span>
      <div v-else class="row-actions">
        <PermissionButton v-if="!row.approved" perm="network:virtual:device" variant="text" size="sm" icon="check" @click="openDevice(row)">批准</PermissionButton>
        <template v-else>
          <PermissionButton perm="network:virtual:device" icon-only icon="edit" label="编辑" @click="openDevice(row)" />
          <!-- 不需要批准的网络会马上重新放行，停用没有意义 -->
          <PermissionButton v-if="selected?.approval" perm="network:virtual:device" icon-only icon="ban" label="停用" @click="block(row)" />
        </template>
        <PermissionButton perm="network:virtual:device" icon-only icon="trash" label="移除" danger @click="removeDevice(row)" />
      </div>
    </template>

    <NetworkForm :open="networkForm" :row="editing" @close="networkForm = false" @saved="onNetworkSaved" />
    <DeviceForm :open="deviceForm" :network="selected" :row="device" @close="deviceForm = false" @saved="list.load()" />
  </ListPage>
</template>
