<script setup lang="ts">
import { ref } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button, DateRangePicker, Field, IconButton, Modal, TextInput, type Column } from '@/components/ui'
import { FileImage, FileUpload, ListPage, PermissionButton } from '@/components/business'
import { filesApi, type FileRow, type UploadedFile } from '@/api'
import { useListPage } from '@/composables/list'
import { confirm } from '@/composables/confirm'
import { pushToast, toastError } from '@/composables/toast'
import { downloadBlob } from '@/utils/download'
import { formatSize } from '@/utils/file'

const list = useListPage<FileRow, { keyword: string; startDate: string; endDate: string }>({
  query: { keyword: '', startDate: '', endDate: '' },
  fetch: params => filesApi.list(params),
  exporter: params => filesApi.export(params),
  exportName: '文件列表.xlsx',
})

const columns: Column[] = [
  { key: 'name', title: '文件名', minWidth: 240, sortable: true },
  { key: 'contentType', title: '类型' },
  { key: 'size', title: '大小', width: 110, align: 'right', sortable: true },
  { key: 'createBy', title: '上传人', width: 130, sortable: true },
  { key: 'createTime', title: '上传时间', width: 168, sortable: true },
  { key: 'actions', title: '操作', width: 120, className: 'col-actions' },
]

const isImage = (row: FileRow) => (row.contentType ?? '').startsWith('image/')
const preview = ref<FileRow | null>(null)

/* ── 上传 ── */
const uploading = ref(false)
const busy = ref(false)
const uploaded = ref<UploadedFile[]>([])

function openUpload() {
  uploaded.value = []
  uploading.value = true
}

function closeUpload() {
  uploading.value = false
  if (uploaded.value.length) list.search()
}

async function download(row: FileRow) {
  try {
    downloadBlob(await filesApi.download(row.url), row.name)
  } catch (error) {
    toastError(error, '文件下载失败')
  }
}

async function remove(ids: number[], message: string) {
  const ok = await confirm({ title: '删除文件', message: `${message}删除后无法恢复，引用它的业务数据将打不开该文件。`, confirmText: '删除', danger: true })
  if (!ok) return
  try {
    await Promise.all(ids.map(id => filesApi.remove(id)))
    pushToast(`已删除 ${ids.length} 个文件`)
  } catch (error) {
    toastError(error, '文件删除失败')
  }
  await list.load()
}
</script>

<template>
  <ListPage title="文件管理" desc="查看系统中已上传的文件，业务表单上传的附件也在这里。" table-title="文件列表" :list="list" :columns="columns" selectable :min-width="900">
    <template #actions>
      <Button variant="primary" icon="upload" @click="openUpload">上传文件</Button>
    </template>

    <template #search>
      <Field label="关键词" wide>
        <TextInput v-model="list.query.keyword" icon="search" placeholder="文件名 / 上传人" clearable @enter="list.search()" />
      </Field>
      <Field label="上传日期" wide>
        <DateRangePicker v-model:start="list.query.startDate" v-model:end="list.query.endDate" />
      </Field>
    </template>

    <template #batch="{ ids }">
      <PermissionButton perm="system:file:remove" variant="text" size="sm" danger @click="remove(ids.map(Number), `确认删除选中的 ${ids.length} 个文件吗？`)">删除</PermissionButton>
    </template>

    <template #cell-name="{ row }">
      <span class="cell-main"><Icon name="file" :size="16" class="faint" /><span class="cell-title ellipsis" style="max-width: 320px" :title="row.name">{{ row.name }}</span></span>
    </template>
    <template #cell-contentType="{ row }"><span class="muted ellipsis" style="display: inline-block; max-width: 200px" :title="row.contentType">{{ row.contentType || '—' }}</span></template>
    <template #cell-size="{ row }"><span class="tnum">{{ formatSize(row.size) }}</span></template>
    <template #cell-createTime="{ row }"><span class="tnum soft">{{ row.createTime }}</span></template>
    <template #cell-actions="{ row }">
      <div class="row-actions">
        <IconButton v-if="isImage(row)" name="eye" label="预览" @click="preview = row" />
        <IconButton name="download" label="下载" @click="download(row)" />
        <PermissionButton perm="system:file:remove" icon-only icon="trash" label="删除" danger @click="remove([row.id], `确认删除文件「${row.name}」吗？`)" />
      </div>
    </template>

    <Modal :open="uploading" title="上传文件" :width="520" @close="closeUpload">
      <FileUpload v-model="uploaded" :limit="10" @busy="busy = $event" />
      <template #footer><Button variant="primary" :loading="busy" @click="closeUpload">完成</Button></template>
    </Modal>

    <Modal :open="Boolean(preview)" :title="preview?.name" :width="760" close-on-overlay @close="preview = null">
      <FileImage v-if="preview" :url="preview.url" :alt="preview.name" />
    </Modal>
  </ListPage>
</template>
