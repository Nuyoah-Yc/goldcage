<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { Button, Modal, TextInput } from '@/components/ui'
import { pushToast, toastError } from '@/composables/toast'
import { desktopApi, type AdoptionCandidate } from '../api'
import StatusBadge from './StatusBadge.vue'

const props = defineProps<{ open: boolean; candidates: AdoptionCandidate[] }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'adopted'): void }>()

const names = reactive<Record<string, string>>({})
const busy = ref('')
const notes = ref<string[]>([])

watch(() => props.open, (open) => {
  if (!open) return
  notes.value = []
  props.candidates.forEach((item) => { names[item.project] = item.project })
})

async function adopt(item: AdoptionCandidate) {
  busy.value = item.project
  try {
    const result = await desktopApi.adopt(item.project, names[item.project]?.trim() || item.project)
    pushToast(`已接入「${names[item.project] || item.project}」`)
    notes.value = result.notes
    emit('adopted')
    if (!result.notes.length && props.candidates.length <= 1) emit('close')
  } catch (error) {
    toastError(error, '接入失败')
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <Modal :open="open" title="接入已有桌面" sub="把用启动脚本创建的桌面登记到数据库，之后都在这里管理。" :width="620" @close="emit('close')">
    <p class="desk-hint">登录密码、代理、数据卷等配置从正在使用的容器中读取，桌面不会中断。以后修改配置并重启时才会重建容器：改用全部桌面共用的入口打开，原来的端口不再使用；分开存放的目录会合并进同一个数据卷，原有文件不会删除。</p>
    <ul v-if="candidates.length" class="adopt-list">
      <li v-for="item in candidates" :key="item.project" class="adopt-item">
        <div class="adopt-info">
          <span class="adopt-line"><b>{{ item.hostname }}</b><StatusBadge :status="item.status" /></span>
          <span class="cell-sub">{{ item.image }} · 端口 {{ item.httpPort }} · {{ item.lanAccess ? '局域网' : '仅本机' }}</span>
          <span v-if="item.directory" class="cell-sub">{{ item.directory }}</span>
        </div>
        <TextInput v-model="names[item.project]" :maxlength="50" placeholder="桌面名称" />
        <Button variant="primary" size="sm" :loading="busy === item.project" @click="adopt(item)">接入</Button>
      </li>
    </ul>
    <p v-else class="desk-hint">没有其他可接入的桌面。</p>
    <p v-for="note in notes" :key="note" class="desk-note is-info"><span>{{ note }}</span></p>
    <template #footer><Button variant="ghost" @click="emit('close')">关闭</Button></template>
  </Modal>
</template>
