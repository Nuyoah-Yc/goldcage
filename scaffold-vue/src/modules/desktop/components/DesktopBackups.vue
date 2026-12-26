<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Button, EmptyState, IconButton, Modal, Field, Switch, TextInput } from '@/components/ui'
import { confirm } from '@/composables/confirm'
import { pushToast, toastError } from '@/composables/toast'
import { formatSize } from '@/utils/file'
import { createLatest } from '@/utils/latest'
import { desktopApi, type DesktopBackup, type DesktopRow, type DesktopStatus, type RuntimeView } from '../api'
import { allowedActions } from '../utils/format'

/* 桌面数据的备份与恢复。两者都在后台执行，进度显示在桌面状态里，结束后自动刷新清单。 */
const props = defineProps<{ row: DesktopRow; runtime: RuntimeView | null }>()

const backups = ref<DesktopBackup[]>([])
const loaded = ref(false)
/** 桌面删除后留下的备份，也可以恢复到这台桌面 */
const showOthers = ref(false)
const own = computed(() => backups.value.filter(item => item.desktopKey === props.row.instanceKey))
const others = computed(() => backups.value.filter(item => item.desktopKey !== props.row.instanceKey))
const visible = computed(() => (showOthers.value ? backups.value : own.value))

const status = computed<DesktopStatus>(() => props.runtime?.status ?? 'unknown')
const running = computed(() => status.value === 'running')
const ready = computed(() => allowedActions(status.value).archive)

const latest = createLatest()
async function load() {
  const isLatest = latest()
  try {
    const list = await desktopApi.backups()
    if (!isLatest()) return
    backups.value = list
    loaded.value = true
  } catch (error) {
    if (isLatest()) toastError(error, '备份清单加载失败')
  }
}
load()
// 备份结束后桌面还要重新启动，状态从「备份中」变走时清单已经是新的
watch(status, (now, before) => { if (before === 'backing_up' && now !== before) load() })

const remark = ref('')
const submitting = ref(false)
async function backup() {
  if (running.value) {
    const ok = await confirm({ title: '备份桌面', message: `备份期间「${props.row.name}」会关闭，完成后自动重新启动。桌面里正在运行的程序会被关闭，请先保存工作。`, confirmText: '开始备份' })
    if (!ok) return
  }
  submitting.value = true
  try {
    await desktopApi.backup(props.row.id, remark.value.trim())
    remark.value = ''
    pushToast('已开始备份')
  } catch (error) {
    toastError(error, '备份失败')
  } finally {
    submitting.value = false
  }
}

/* ── 恢复：会清空现有数据，要求输入桌面名称 ── */
const restoring = ref<DesktopBackup | null>(null)
const shown = ref<DesktopBackup | null>(null)
const typed = ref('')
watch(restoring, (item) => { if (item) { shown.value = item; typed.value = '' } })
const blocked = computed(() => typed.value.trim() !== props.row.name || !ready.value)

async function restore() {
  if (!restoring.value || blocked.value) return
  submitting.value = true
  try {
    await desktopApi.restore(props.row.id, restoring.value.key)
    pushToast('已开始恢复')
    restoring.value = null
  } catch (error) {
    toastError(error, '恢复失败')
  } finally {
    submitting.value = false
  }
}

async function remove(item: DesktopBackup) {
  const ok = await confirm({ title: '删除备份', message: `确认删除「${item.desktopName}」在 ${item.createdAt} 的备份吗？删除后无法找回。`, confirmText: '删除', danger: true })
  if (!ok) return
  try {
    await desktopApi.removeBackup(item.key)
    pushToast('备份已删除')
  } catch (error) {
    toastError(error, '备份删除失败')
  }
  await load()
}
</script>

<template>
  <div class="stack">
    <p class="desk-hint">备份包含登录状态、浏览器资料和存在数据卷里的文件，不包含宿主机目录和另外安装的系统软件。备份能直接登录里面的账号，请妥善保管。</p>
    <form class="desk-backup-new" @submit.prevent="backup">
      <TextInput v-model="remark" placeholder="备注，如：升级前" :maxlength="200" />
      <Button type="submit" variant="primary" icon="database" :loading="submitting && !restoring" :disabled="!ready">立即备份</Button>
    </form>

    <Switch v-if="others.length" v-model="showOthers" :label="`显示其他桌面的 ${others.length} 份备份`" />

    <ul v-if="visible.length" class="adopt-list desk-backups">
      <li v-for="item in visible" :key="item.key" class="adopt-item">
        <div class="adopt-info">
          <span class="adopt-line"><b class="tnum">{{ item.createdAt }}</b><span class="soft tnum">{{ formatSize(item.sizeBytes) }}</span></span>
          <span v-if="item.desktopKey !== row.instanceKey" class="cell-sub">来自「{{ item.desktopName }}」</span>
          <span v-if="item.remark" class="cell-sub">{{ item.remark }}</span>
          <span class="cell-sub">{{ item.targets.join('、') }} · {{ item.operator }}</span>
        </div>
        <div class="row-actions">
          <Button size="sm" icon="refresh" :disabled="!ready" @click="restoring = item">恢复</Button>
          <IconButton name="trash" label="删除备份" danger @click="remove(item)" />
        </div>
      </li>
    </ul>
    <EmptyState v-else-if="loaded" icon="database" title="还没有备份" desc="升级镜像、清理数据或删除桌面之前，建议先备份一次。" />
    <span v-else class="skeleton" style="height: 72px" />

    <Modal :open="Boolean(restoring)" title="恢复备份" :width="520" @close="restoring = null">
      <form class="form-grid" novalidate @submit.prevent="restore">
        <p class="desk-hint span-2">
          「{{ row.name }}」现有的{{ shown?.targets.join('、') }}会被清空，换成 {{ shown?.createdAt }} {{ shown && shown.desktopKey !== row.instanceKey ? `「${shown.desktopName}」` : '' }}的备份，无法撤销。
          需要保留现在的数据时，请先备份一次。{{ running ? '桌面会关闭，恢复后自动重新启动。' : '' }}恢复过程不能中途取消。
        </p>
        <Field :label="`输入桌面名称「${row.name}」以确认`" span>
          <TextInput v-model="typed" :placeholder="row.name" autocomplete="off" />
        </Field>
        <button type="submit" hidden aria-hidden="true" tabindex="-1" />
      </form>
      <template #footer>
        <Button variant="ghost" @click="restoring = null">取消</Button>
        <Button variant="danger" :loading="submitting" :disabled="blocked" @click="restore">清空并恢复</Button>
      </template>
    </Modal>
  </div>
</template>
