<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { DateRangePicker, Field, Select, Tag, TextInput, type Column } from '@/components/ui'
import { ListPage, PermissionButton } from '@/components/business'
import { useListPage } from '@/composables/list'
import { hasPermission } from '@/directives/permission'
import { alertApi, type AlertRow, type AlertSetting } from '../../api'
import { openCount, refreshOpenAlerts } from '../../open'
import { CHANNELS, formatLasted, KINDS, noticeText } from '../../utils/format'
import SettingDialog from '../../components/SettingDialog.vue'

const list = useListPage<AlertRow, { state: string; kind: string; keyword: string; startDate: string; endDate: string }>({
  query: { state: '', kind: '', keyword: '', startDate: '', endDate: '' },
  fetch: alertApi.list,
})
const columns: Column[] = [
  { key: 'state', title: '状态', width: 100 },
  { key: 'problem', title: '问题', minWidth: 180 },
  { key: 'detail', title: '原因', minWidth: 280 },
  { key: 'startedAt', title: '发生时间', width: 160, sortable: true },
  { key: 'seconds', title: '持续', width: 130, sortable: true },
  { key: 'notice', title: '通知', width: 120 },
]
const STATES = [{ label: '全部状态', value: '' }, { label: '未恢复', value: 'open' }, { label: '已恢复', value: 'resolved' }]
const KIND_OPTIONS = [{ label: '全部类型', value: '' }, ...Object.entries(KINDS).map(([value, label]) => ({ label, value }))]

/* 铃铛查到数量变化时，列表跟着刷新 */
watch(openCount, () => list.load())

const setting = ref<AlertSetting | null>(null)
const editing = ref(false)
const canEdit = computed(() => hasPermission('alert:setting:edit'))
async function loadSetting() {
  if (!canEdit.value) return
  try { setting.value = await alertApi.setting() } catch { /* 只影响下面的说明文字 */ }
}
const push = computed(() => {
  if (!setting.value) return ''
  return setting.value.channel === 'none' ? '还没有设置推送，故障只会显示在这里。' : `故障会推送到${CHANNELS[setting.value.channel].label}。`
})
onMounted(() => {
  loadSetting()
  if (hasPermission('alert:record:list')) refreshOpenAlerts().catch(() => { /* 铃铛会定期重试 */ })
})
</script>

<template>
  <ListPage title="故障告警" :desc="`后台每 30 秒巡检一次，持续约一分半没有好转的问题会记在这里。${push}`" table-title="告警记录" :list="list" :columns="columns" :min-width="980">
    <template #actions>
      <PermissionButton perm="alert:setting:edit" icon="gear" @click="editing = true">告警设置</PermissionButton>
    </template>

    <template #search>
      <Field label="关键词" wide>
        <TextInput v-model="list.query.keyword" icon="search" placeholder="桌面名称 / 原因" clearable @enter="list.search()" />
      </Field>
      <Field label="状态"><Select v-model="list.query.state" :options="STATES" /></Field>
      <Field label="类型"><Select v-model="list.query.kind" :options="KIND_OPTIONS" /></Field>
      <Field label="发生日期" wide>
        <DateRangePicker v-model:start="list.query.startDate" v-model:end="list.query.endDate" />
      </Field>
    </template>

    <template #cell-state="{ row }"><Tag :tone="row.resolvedAt ? 'ok' : 'danger'" dot>{{ row.resolvedAt ? '已恢复' : '未恢复' }}</Tag></template>
    <template #cell-problem="{ row }">
      <div>
        <span class="cell-title">{{ row.title }}</span>
        <div class="cell-sub">{{ row.target }}</div>
      </div>
    </template>
    <template #cell-detail="{ row }"><span class="muted alert-detail">{{ row.detail }}</span></template>
    <template #cell-startedAt="{ row }"><span class="tnum soft">{{ row.startedAt }}</span></template>
    <template #cell-seconds="{ row }"><span class="tnum soft">{{ formatLasted(row.seconds) }}</span></template>
    <template #cell-notice="{ row }">
      <span :class="row.noticeState === 'failed' ? 'alert-undelivered' : 'soft'" :title="row.noticeError ?? undefined">{{ noticeText(row) }}</span>
      <div v-if="row.noticeError" class="cell-sub">{{ row.noticeError }}</div>
    </template>

    <SettingDialog :open="editing" @close="editing = false" @saved="loadSetting" />
  </ListPage>
</template>

<style scoped>
.alert-detail { white-space: normal; overflow-wrap: anywhere; }
.alert-undelivered { color: var(--red-text); }
</style>
