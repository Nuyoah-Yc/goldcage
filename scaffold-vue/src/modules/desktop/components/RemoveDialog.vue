<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Button, Field, Modal, RadioGroup, TextInput, type RadioOption } from '@/components/ui'
import { toastError } from '@/composables/toast'
import { hasPermission } from '@/directives/permission'
import { desktopApi, type DesktopRow, type RemoveScope } from '../api'

const props = defineProps<{ row: DesktopRow | null }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'submitted'): void }>()

const current = ref<DesktopRow | null>(null)
const scope = ref<RemoveScope>('CONTAINER')
const typed = ref('')
const saving = ref(false)

watch(() => props.row, (row) => {
  if (!row) return
  current.value = row
  scope.value = 'CONTAINER'
  typed.value = ''
})

const options = computed<Array<RadioOption<RemoveScope>>>(() => [
  ...(current.value?.composeProject
    ? [{ label: '只移出管理', value: 'RECORD' as const, desc: '容器保持现在的状态，之后可以重新接入。' }]
    : []),
  { label: '删除容器，保留数据', value: 'CONTAINER', desc: '登录状态和文件留在原来的数据卷或宿主机目录里，新建桌面时可以再次使用。' },
  { label: '删除容器和数据卷', value: 'DATA', desc: '登录状态、浏览器资料和桌面里的文件一起删除。宿主机目录、与其他桌面共用的数据卷和已有的备份会保留。' },
])
const blocked = computed(() => scope.value === 'DATA' && typed.value.trim() !== current.value?.name)

async function submit() {
  if (!current.value || blocked.value) return
  saving.value = true
  try {
    await desktopApi.removeWith(current.value.id, scope.value)
    emit('submitted')
    emit('close')
  } catch (error) {
    toastError(error, '删除失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Modal :open="Boolean(row)" :title="`删除「${current?.name}」`" :width="520" @close="emit('close')">
    <form class="form-grid" novalidate @submit.prevent="submit">
      <Field label="删除范围" group span>
        <RadioGroup v-model="scope" :options="options" />
      </Field>
      <Field v-if="scope === 'DATA'" :label="`输入桌面名称「${current?.name}」以确认`" span>
        <TextInput v-model="typed" :placeholder="current?.name" autocomplete="off" />
      </Field>
      <p v-if="scope !== 'RECORD'" class="desk-hint span-2">
        数据位置：<span class="code-chip">{{ current?.homeSource }}</span>
      </p>
      <p v-if="scope === 'DATA' && hasPermission('desktop:instance:backup')" class="desk-hint span-2">没有备份就无法找回。需要留底时，先在桌面详情的「备份」里备份一次。</p>
      <button type="submit" hidden aria-hidden="true" tabindex="-1" />
    </form>
    <template #footer>
      <Button variant="ghost" @click="emit('close')">取消</Button>
      <Button variant="danger" :loading="saving" :disabled="blocked" @click="submit">{{ scope === 'RECORD' ? '移出管理' : '删除' }}</Button>
    </template>
  </Modal>
</template>
