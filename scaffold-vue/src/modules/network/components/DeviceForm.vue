<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { Field, TextInput } from '@/components/ui'
import { FormDialog } from '@/components/business'
import { pushToast, toastError } from '@/composables/toast'
import { pattern, required, validate } from '@/utils/validate'
import { networkApi, type DeviceRow, type NetworkRow } from '../api'
import { DEVICE_ID, IPV4 } from '../utils/format'

const props = defineProps<{
  open: boolean
  network: NetworkRow | null
  /** 为空表示提前登记一台还没有加入的设备 */
  row: DeviceRow | null
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved'): void }>()

const form = reactive({ id: '', name: '', ip: '' })
const errors = ref<Partial<Record<keyof typeof form, string>>>({})
const saving = ref(false)
/** 新登记和等待批准的设备，提交后直接批准 */
const approving = computed(() => !props.row?.approved)

watch(() => props.open, (open) => {
  if (!open) return
  Object.assign(form, { id: props.row?.id ?? '', name: props.row?.name ?? '', ip: props.row?.ip ?? '' })
  errors.value = {}
})

async function submit() {
  errors.value = validate({ ...form, id: form.id.trim() }, {
    id: [required('请输入设备 ID'), pattern(DEVICE_ID, '设备 ID 是 10 位数字和字母 a 到 f')],
    ip: [pattern(IPV4, '地址格式不正确')],
  })
  if (Object.keys(errors.value).length || !props.network) return
  saving.value = true
  try {
    await networkApi.saveDevice(props.network.id, form.id.trim().toLowerCase(), {
      name: form.name,
      // 地址没有改动时不传，避免把自动分配的变成固定的
      ip: form.ip.trim() === (props.row?.ip ?? '') ? undefined : form.ip.trim(),
      approved: approving.value ? true : undefined,
    })
    pushToast(approving.value ? '设备已批准' : '设备已保存')
    emit('saved')
    emit('close')
  } catch (error) {
    toastError(error, '保存失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <FormDialog
    :open="open"
    :title="!row ? '添加设备' : approving ? '批准设备' : '编辑设备'"
    :sub="row ? undefined : '提前登记后，设备一加入就能使用，不用再批准。'"
    :width="520"
    :saving="saving"
    :submit-text="!row ? '添加' : approving ? '批准' : '保存'"
    @close="emit('close')"
    @submit="submit"
  >
    <Field label="设备 ID" required span :error="errors.id" :hint="row ? undefined : '10 位，在这台设备的 ZeroTier 客户端里可以看到，叫 My Address 或 Node ID'">
      <TextInput v-model="form.id" :disabled="!!row" placeholder="如：a1b2c3d4e5" :invalid="!!errors.id" />
    </Field>
    <Field label="名称" span>
      <TextInput v-model="form.name" placeholder="如：小王的笔记本" :maxlength="50" />
    </Field>
    <Field label="固定地址" span :error="errors.ip" :hint="`留空自动分配${network?.subnet ? `，网段是 ${network.subnet}` : ''}`">
      <TextInput v-model="form.ip" placeholder="自动分配" :invalid="!!errors.ip" />
    </Field>
  </FormDialog>
</template>
