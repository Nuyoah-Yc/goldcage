<script setup lang="ts">
import { ref, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import Button from '@/components/ui/Button.vue'
import FileDrop from '@/components/ui/FileDrop.vue'
import Modal from '@/components/ui/Modal.vue'
import type { ImportResult } from '@/api'
import { pushToast, toastError } from '@/composables/toast'
import { downloadBlob } from '@/utils/download'
import { fileProblem, formatSize } from '@/utils/file'

/* ============================================================
   Excel 导入弹窗：下载模板 → 选文件 → 导入。
   后端整批校验，有一行出错就全部不写入，并逐行列出原因。
   ============================================================ */
const props = defineProps<{
  open: boolean
  title: string
  sub?: string
  /** 模板文件名，如 用户导入模板.xlsx */
  templateName: string
  template: () => Promise<Blob>
  submit: (file: File) => Promise<ImportResult>
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'done'): void }>()

const RULE = { accept: '.xlsx', maxSizeMb: 20 }
const file = ref<File | null>(null)
const result = ref<ImportResult | null>(null)
const loadingTemplate = ref(false)
const importing = ref(false)

watch(() => props.open, (open) => {
  if (!open) return
  file.value = null
  result.value = null
})

function pick([picked]: File[]) {
  const problem = fileProblem(picked, RULE)
  if (problem) {
    pushToast(problem, 'danger')
    return
  }
  file.value = picked
  result.value = null
}

async function downloadTemplate() {
  loadingTemplate.value = true
  try {
    downloadBlob(await props.template(), props.templateName)
  } catch (error) {
    toastError(error, '模板下载失败')
  } finally {
    loadingTemplate.value = false
  }
}

async function run() {
  if (!file.value) {
    pushToast('请先选择要导入的文件', 'danger')
    return
  }
  importing.value = true
  try {
    const data = await props.submit(file.value)
    if (data.errorCount) {
      result.value = data
      // 修改后的文件需要重新选择，浏览器不允许继续读取已变化的文件
      file.value = null
      return
    }
    pushToast(`已导入 ${data.imported} 条数据`)
    emit('done')
    emit('close')
  } catch (error) {
    toastError(error, '导入失败')
  } finally {
    importing.value = false
  }
}
</script>

<template>
  <Modal :open="open" :title="title" :sub="sub" :width="560" @close="emit('close')">
    <div class="import-body">
      <div class="import-template">
        <span class="soft">请按模板填写，标 * 的列必填，示例行不会导入，单次最多 1000 行。</span>
        <Button variant="secondary" size="sm" icon="download" :loading="loadingTemplate" @click="downloadTemplate">下载模板</Button>
      </div>
      <FileDrop :accept="RULE.accept" :disabled="importing" :title="file ? '重新选择' : undefined" hint="仅支持 .xlsx 文件" @pick="pick" />
      <p v-if="file" class="file-item">
        <Icon name="file" :size="15" />
        <span class="file-name ellipsis" :title="file.name">{{ file.name }}</span>
        <span class="file-meta tnum">{{ formatSize(file.size) }}</span>
      </p>
      <section v-if="result" class="import-errors" role="alert">
        <p class="import-summary"><Icon name="alert" :size="15" />共 {{ result.total }} 行，其中 {{ result.errorCount }} 行有误，本次没有导入任何数据。请修改后重新选择文件。</p>
        <ol class="import-rows">
          <li v-for="e in result.errors" :key="e.row"><b class="tnum">第 {{ e.row }} 行</b><span>{{ e.message }}</span></li>
        </ol>
        <p v-if="result.errors.length < result.errorCount" class="faint">仅列出前 {{ result.errors.length }} 行。</p>
      </section>
    </div>
    <template #footer>
      <Button variant="ghost" @click="emit('close')">取消</Button>
      <Button variant="primary" :loading="importing" @click="run">开始导入</Button>
    </template>
  </Modal>
</template>
