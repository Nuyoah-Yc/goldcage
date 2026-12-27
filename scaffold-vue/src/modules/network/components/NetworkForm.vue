<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { Field, Switch, TextInput } from '@/components/ui'
import { FormDialog } from '@/components/business'
import { pushToast, toastError } from '@/composables/toast'
import { pattern, required, validate } from '@/utils/validate'
import { networkApi, type NetworkRow } from '../api'
import { SUBNET } from '../utils/format'

const props = defineProps<{
  open: boolean
  /** 为空表示新增 */
  row: NetworkRow | null
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved', id: string): void }>()

const form = reactive({ name: '', subnet: '', approval: true })
const errors = ref<Partial<Record<keyof typeof form, string>>>({})
const saving = ref(false)

watch(() => props.open, (open) => {
  if (!open) return
  Object.assign(form, { name: props.row?.name ?? '', subnet: props.row?.subnet ?? '', approval: props.row?.approval ?? true })
  errors.value = {}
})

async function submit() {
  errors.value = validate({ ...form }, {
    name: [required('请输入网络名称')],
    subnet: props.row ? [] : [pattern(SUBNET, '应为 10.10.20.0/24 这样的写法，掩码在 /16 到 /28 之间')],
  })
  if (Object.keys(errors.value).length) return
  saving.value = true
  try {
    let id = props.row?.id
    if (id) await networkApi.update(id, { name: form.name, approval: form.approval })
    else id = (await networkApi.create({ ...form })).id
    pushToast(props.row ? '网络已保存' : '网络已创建')
    emit('saved', id)
    emit('close')
  } catch (error) {
    toastError(error, '保存失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <FormDialog :open="open" :title="row ? `编辑「${row.name}」` : '新增网络'" :width="560" :saving="saving" :submit-text="row ? '保存' : '创建'" @close="emit('close')" @submit="submit">
    <Field label="网络名称" required span :error="errors.name">
      <TextInput v-model="form.name" placeholder="如：远程办公" :maxlength="50" :invalid="!!errors.name" />
    </Field>
    <Field label="网段" span :error="errors.subnet" :hint="row ? '创建后不能修改，需要换网段时请新建一个网络' : '留空自动选择。手动填写时，不要和家里、公司的网络相同'">
      <TextInput v-model="form.subnet" placeholder="自动选择" :disabled="!!row" :invalid="!!errors.subnet" />
    </Field>
    <Field label="新设备" group span :hint="form.approval ? '设备加入后要在这里批准，才能连接桌面。' : '任何人只要知道网络 ID 就能加入，并看到桌面的登录页。'">
      <Switch v-model="form.approval" :label="form.approval ? '需要批准' : '不需要批准'" />
    </Field>
  </FormDialog>
</template>
