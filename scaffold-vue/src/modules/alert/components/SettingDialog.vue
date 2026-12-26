<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { Button, Field, Select, Switch, TextInput } from '@/components/ui'
import { FormDialog } from '@/components/business'
import { pushToast, toastError } from '@/composables/toast'
import { range, required, validate } from '@/utils/validate'
import { alertApi, type AlertChannel, type AlertSetting, type AlertSettingRequest } from '../api'
import { CHANNELS } from '../utils/format'

/* 推送方式与阈值。已保存的地址和密钥不会返回，留空表示不变。 */
const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved'): void }>()

const OPTIONS = [{ label: '不推送，只在后台显示', value: 'none' as AlertChannel }, ...Object.entries(CHANNELS).map(([value, meta]) => ({ label: meta.label, value: value as AlertChannel }))]

const saved = ref<AlertSetting | null>(null)
const form = reactive({ channel: 'none' as AlertChannel, url: '', secret: '', clearSecret: false, minFreeGb: 20 as number | null, checkNetwork: true })
const errors = ref<Record<string, string>>({})
const saving = ref(false)
const testing = ref(false)

const meta = computed(() => (form.channel === 'none' ? null : CHANNELS[form.channel]))
/** 没有换推送方式时，可以沿用已保存的地址和密钥 */
const kept = computed(() => (saved.value?.channel === form.channel ? saved.value : null))

watch(() => props.open, async (open) => {
  if (!open) return
  errors.value = {}
  try {
    saved.value = await alertApi.setting()
    const { channel, minFreeGb, checkNetwork } = saved.value
    Object.assign(form, { channel, minFreeGb, checkNetwork, url: '', secret: '', clearSecret: false })
  } catch (error) {
    toastError(error, '设置加载失败')
    emit('close')
  }
})
watch(() => form.channel, () => { errors.value = {}; form.url = ''; form.secret = ''; form.clearSecret = false })

function body(): AlertSettingRequest | null {
  errors.value = validate(form, {
    minFreeGb: [required('请输入磁盘告警线'), range(1, 10000, '要在 1 到 10000 GB 之间')],
    ...(meta.value && !kept.value?.urlHint ? { url: [required('请填写推送地址')] } : {}),
  }) as Record<string, string>
  if (Object.keys(errors.value).length) return null
  const secret = form.clearSecret ? '' : form.secret.trim()
  return {
    channel: form.channel, minFreeGb: Number(form.minFreeGb), checkNetwork: form.checkNetwork,
    ...(form.url.trim() ? { url: form.url.trim() } : {}),
    ...(secret || form.clearSecret ? { secret } : {}),
  }
}

async function save() {
  const request = body()
  if (!request) return
  saving.value = true
  try {
    await alertApi.saveSetting(request)
    pushToast('告警设置已保存')
    emit('saved')
    emit('close')
  } catch (error) {
    toastError(error, '保存失败')
  } finally {
    saving.value = false
  }
}

async function sendTest() {
  const request = body()
  if (!request) return
  testing.value = true
  try {
    await alertApi.test(request)
    pushToast('测试消息已发送，请到群里查看')
  } catch (error) {
    toastError(error, '发送失败')
  } finally {
    testing.value = false
  }
}
</script>

<template>
  <FormDialog :open="open" title="告警设置" sub="故障发生和恢复时各通知一次" :saving="saving" @close="emit('close')" @submit="save">
    <Field label="推送到" span>
      <Select v-model="form.channel" :options="OPTIONS" />
    </Field>
    <template v-if="meta">
      <Field label="推送地址" span :required="!kept?.urlHint" :error="errors.url" :hint="meta.hint">
        <TextInput v-model="form.url" autocomplete="off" :maxlength="500" :invalid="!!errors.url" :placeholder="kept?.urlHint ? `已保存 ${kept.urlHint}，留空表示不变` : meta.sample" />
      </Field>
      <Field v-if="meta.signed" label="签名密钥" span>
        <TextInput v-model="form.secret" type="password" autocomplete="new-password" :maxlength="200" :disabled="form.clearSecret" :placeholder="kept?.secretSet ? '已设置，留空表示不变' : '没有启用签名时留空'" />
      </Field>
      <Field v-if="meta.signed && kept?.secretSet" group span>
        <Switch v-model="form.clearSecret" label="清除已保存的签名密钥" />
      </Field>
      <Field group span>
        <div><Button variant="secondary" icon="bell" :loading="testing" @click="sendTest">发送测试消息</Button></div>
      </Field>
    </template>
    <Field label="磁盘剩余低于多少 GB 时告警" required :error="errors.minFreeGb">
      <TextInput v-model="form.minFreeGb" type="number" :invalid="!!errors.minFreeGb" />
    </Field>
    <Field label="上网检测" group hint="每 5 分钟从运行中的桌面访问一次公网，代理断开时能及时发现。">
      <Switch v-model="form.checkNetwork" :label="form.checkNetwork ? '定期检测' : '不检测'" />
    </Field>
  </FormDialog>
</template>
