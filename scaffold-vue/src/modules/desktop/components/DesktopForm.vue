<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { Field, RadioGroup, Segmented, Select, Switch, TextInput, type SelectOption } from '@/components/ui'
import { FormDialog } from '@/components/business'
import { pushToast, toastError } from '@/composables/toast'
import { formatSize } from '@/utils/file'
import { pattern, required, validate, type Rule } from '@/utils/validate'
import { desktopApi, type DesktopOptions, type DesktopRow, type DesktopWriteRequest, type ProxyType } from '../api'

const props = defineProps<{
  open: boolean
  /** 为空表示新增 */
  row: DesktopRow | null
  running: boolean
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved'): void }>()

type Tab = 'basic' | 'network' | 'storage'
const TABS = [{ label: '基本设置', value: 'basic' as Tab }, { label: '访问与网络', value: 'network' as Tab }, { label: '显示与存储', value: 'storage' as Tab }]
const PROXIES = [{ label: 'SOCKS5', value: 'socks5' as ProxyType }, { label: 'HTTP', value: 'http' as ProxyType }, { label: '直连', value: 'direct' as ProxyType }]
const SCOPES = [
  { label: '仅本机', value: 'local', desc: '只能在运行 Docker 的这台电脑上打开。' },
  { label: '局域网', value: 'lan', desc: '同一网络的其他设备也能打开，建议同时设置 HTTPS 端口。' },
]
const SCALES = [{ label: '1 倍 · 普通屏', value: 1 }, { label: '2 倍 · 高分屏', value: 2 }]

const emptyForm = () => ({
  name: '', remark: '', image: '', hostname: '', timezone: '', pageTitle: 'Desktop', scale: 1,
  memoryGb: 6 as number | null, cpuLimit: null as number | null,
  scope: 'local', httpPort: null as number | null, httpsPort: null as number | null, allowedOrigins: '',
  loginUser: 'desktop', loginPassword: '',
  proxyType: 'socks5' as ProxyType, proxyHost: '', proxyPort: null as number | null, proxyUsername: '', proxyPassword: '',
  clearProxyPassword: false, hostAccess: false, microphone: false, webcam: false,
  homeSource: '', skillsSource: '', desktopSource: '', downloadsSource: '', codeSource: '',
  /** 新增：保存后启动；编辑运行中的桌面：保存后重启 */
  apply: true,
})
type Form = ReturnType<typeof emptyForm>

const form = reactive<Form>(emptyForm())
const errors = ref<Partial<Record<keyof Form, string>>>({})
const tab = ref<Tab>('basic')
const saving = ref(false)
const options = ref<DesktopOptions | null>(null)
const editing = computed(() => props.row !== null)

const images = computed<SelectOption[]>(() => {
  const list: SelectOption[] = (options.value?.images ?? []).map(item => ({ label: item.name, value: item.name, hint: formatSize(item.sizeBytes) }))
  // 正在使用的镜像可能已从本机删除，仍要能显示
  if (form.image && !list.some(item => item.value === form.image)) list.unshift({ label: form.image, value: form.image, hint: options.value ? '本机没有' : undefined })
  return list
})
const zones = ((Intl as unknown as { supportedValuesOf?: (key: string) => string[] }).supportedValuesOf?.('timeZone') ?? ['America/New_York', 'America/Los_Angeles', 'Asia/Shanghai'])

let loadId = 0
watch(() => props.open, async (open) => {
  if (!open) return
  const current = ++loadId
  Object.assign(form, emptyForm())
  errors.value = {}
  tab.value = 'basic'
  options.value = null
  const row = props.row
  if (row) {
    Object.assign(form, {
      name: row.name, remark: row.remark ?? '', image: row.image, hostname: row.hostname, timezone: row.timezone, pageTitle: row.pageTitle, scale: row.scale,
      memoryGb: row.memoryMb / 1024, cpuLimit: row.cpuLimit, scope: row.lanAccess ? 'lan' : 'local', httpPort: row.httpPort, httpsPort: row.httpsPort,
      allowedOrigins: row.allowedOrigins ?? '', loginUser: row.loginUser, proxyType: row.proxyType, proxyHost: row.proxyHost ?? '', proxyPort: row.proxyPort,
      proxyUsername: row.proxyUsername ?? '', hostAccess: row.hostAccess, microphone: row.microphone, webcam: row.webcam,
      homeSource: row.homeSource, skillsSource: row.skillsSource, desktopSource: row.desktopSource, downloadsSource: row.downloadsSource, codeSource: row.codeSource,
    })
  }
  try {
    const data = await desktopApi.options()
    if (current !== loadId) return
    options.value = data
    if (row) return
    const { memoryMb, image, proxyHost, ...rest } = data.defaults
    Object.assign(form, rest, { image: image ?? '', proxyHost: proxyHost ?? '', memoryGb: memoryMb / 1024 })
  } catch (error) {
    if (current === loadId) toastError(error, '可选项加载失败')
  }
})

const range = (min: number, max: number, message: string): Rule => (value) => {
  if (value === null || value === undefined || value === '') return undefined
  const number = Number(value)
  return Number.isFinite(number) && number >= min && number <= max ? undefined : message
}
const port = (label: string): Rule => value => (value !== null && !Number.isInteger(value) ? `${label}应为整数` : range(1024, 65535, `${label}要在 1024 到 65535 之间`)(value))
const whenProxied = (rule: Rule): Rule => value => (form.proxyType === 'direct' ? undefined : rule(value))
const source = pattern(/^([a-zA-Z0-9][a-zA-Z0-9_.-]{1,127}|[A-Za-z]:[\\/].+|\/.+)$/, '填写数据卷名，或宿主机目录的完整路径')

const TAB_OF: Partial<Record<keyof Form, Tab>> = {
  httpPort: 'network', httpsPort: 'network', allowedOrigins: 'network', proxyHost: 'network', proxyPort: 'network',
  pageTitle: 'storage', homeSource: 'storage', skillsSource: 'storage', desktopSource: 'storage', downloadsSource: 'storage', codeSource: 'storage',
}

function check() {
  errors.value = validate({ ...form }, {
    name: [required('请输入桌面名称')],
    image: [required('请选择桌面镜像')],
    hostname: [pattern(/^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/, '只能使用字母、数字和连字符')],
    timezone: [required('请选择时区')],
    memoryGb: [required('请输入内存上限'), range(2, 1024, '内存上限不能低于 2 GB')],
    cpuLimit: [range(0.5, 512, 'CPU 上限不能低于 0.5 核')],
    loginUser: [required('请输入登录账号'), pattern(/^[A-Za-z0-9._-]{1,32}$/, '只能使用英文字母、数字和 . _ -')],
    loginPassword: [pattern(/^[A-Za-z0-9._~-]{16,128}$/, '至少 16 位，只能使用英文字母、数字和 . _ ~ -')],
    httpPort: [required('请输入网页端口'), port('网页端口')],
    httpsPort: [port('HTTPS 端口'), value => (value && value === form.httpPort ? '不能与网页端口相同' : undefined)],
    proxyHost: [whenProxied(required('请输入代理地址')), whenProxied(pattern(/^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$/, '填写 IP 或域名，不带协议和端口'))],
    proxyPort: [whenProxied(required('请输入代理端口')), whenProxied(range(1, 65535, '端口要在 1 到 65535 之间'))],
    pageTitle: [required('请输入页面标题')],
    homeSource: [source], skillsSource: [source], desktopSource: [source], downloadsSource: [source], codeSource: [source],
  })
  const [first] = Object.keys(errors.value) as (keyof Form)[]
  // 出错的字段可能在另一页，先切过去
  if (first && !(Object.keys(errors.value) as (keyof Form)[]).some(key => (TAB_OF[key] ?? 'basic') === tab.value)) tab.value = TAB_OF[first] ?? 'basic'
  return !first
}

function payload(): DesktopWriteRequest {
  const { memoryGb, scope, clearProxyPassword, apply, proxyPassword, cpuLimit, httpPort, httpsPort, proxyPort, proxyHost, ...rest } = form
  const direct = form.proxyType === 'direct'
  return {
    ...rest,
    memoryMb: Math.round(Number(memoryGb) * 1024),
    cpuLimit: cpuLimit ?? 0,
    lanAccess: scope === 'lan',
    httpPort: httpPort ?? undefined,
    httpsPort: httpsPort ?? 0,
    proxyHost: direct ? undefined : proxyHost,
    proxyPort: direct ? undefined : proxyPort ?? undefined,
    // 不修改时不传，后端保持原密码
    proxyPassword: clearProxyPassword ? '' : proxyPassword || undefined,
    ...(editing.value ? {} : { start: apply }),
  }
}

async function submit() {
  if (!check()) return
  saving.value = true
  try {
    if (props.row) {
      const { restartRequired } = await desktopApi.save(props.row.id, payload())
      // 只改名称、备注这类不影响容器的内容时，不打断正在使用的桌面
      const pending = props.running && restartRequired
      if (pending && form.apply) await desktopApi.operate(props.row.id, 'restart')
      pushToast(pending ? (form.apply ? '已保存，正在重启桌面' : '已保存，重启桌面后生效') : '桌面配置已保存')
    } else {
      await desktopApi.create(payload())
      pushToast(form.apply ? '桌面已创建，正在启动' : '桌面已创建')
    }
    emit('saved')
    emit('close')
  } catch (error) {
    toastError(error, '保存失败')
  } finally {
    saving.value = false
  }
}

const SOURCES: Array<{ key: 'homeSource' | 'skillsSource' | 'desktopSource' | 'downloadsSource' | 'codeSource'; label: string; hint: string }> = [
  { key: 'homeSource', label: '用户数据', hint: '登录状态、浏览器资料和个人设置' },
  { key: 'codeSource', label: '代码目录', hint: '桌面内 /workspace/code' },
  { key: 'downloadsSource', label: '下载目录', hint: '桌面内 /workspace/Downloads' },
  { key: 'desktopSource', label: '共享桌面目录', hint: '桌面内 /workspace/Desktop' },
  { key: 'skillsSource', label: '技能目录', hint: '桌面内 /skills' },
]
</script>

<template>
  <FormDialog
    :open="open"
    :title="editing ? `编辑「${row?.name}」` : '新增桌面'"
    sub="配置保存在数据库，启动时按这里的设置创建容器。"
    :width="720"
    :saving="saving"
    :submit-text="editing ? '保存' : form.apply ? '创建并启动' : '创建'"
    @close="emit('close')"
    @submit="submit"
  >
    <div class="span-2"><Segmented v-model="tab" label="配置分类" :options="TABS" /></div>

    <template v-if="tab === 'basic'">
      <Field label="桌面名称" required :error="errors.name">
        <TextInput v-model="form.name" placeholder="如：设计组 01" :maxlength="50" :invalid="!!errors.name" />
      </Field>
      <Field label="桌面镜像" required group :error="errors.image" :hint="options && !options.images.length ? '本机还没有桌面镜像，请先构建' : undefined">
        <Select v-model="form.image" :options="images" placeholder="选择本机镜像" :invalid="!!errors.image" empty-text="本机没有桌面镜像" />
      </Field>
      <Field label="内存上限（GB）" required :error="errors.memoryGb">
        <TextInput v-model="form.memoryGb" type="number" :invalid="!!errors.memoryGb" />
      </Field>
      <Field label="CPU 上限（核）" :error="errors.cpuLimit" hint="留空不限制">
        <TextInput v-model="form.cpuLimit" type="number" placeholder="不限制" :invalid="!!errors.cpuLimit" />
      </Field>
      <Field label="登录账号" required :error="errors.loginUser" hint="打开桌面网页时使用">
        <TextInput v-model="form.loginUser" autocomplete="off" :invalid="!!errors.loginUser" />
      </Field>
      <Field label="登录密码" :error="errors.loginPassword" :hint="editing ? '留空表示不修改' : '留空自动生成高强度密码'">
        <TextInput v-model="form.loginPassword" type="password" autocomplete="new-password" :placeholder="editing ? '不修改' : '自动生成'" :invalid="!!errors.loginPassword" />
      </Field>
      <Field label="主机名" :error="errors.hostname" hint="桌面里的程序能看到，建议像一台普通电脑">
        <TextInput v-model="form.hostname" :maxlength="63" placeholder="自动生成" :invalid="!!errors.hostname" />
      </Field>
      <Field label="时区" required group :error="errors.timezone">
        <Select v-model="form.timezone" :options="zones" filterable :invalid="!!errors.timezone" />
      </Field>
      <Field label="备注" span>
        <TextInput v-model="form.remark" multiline :rows="2" :maxlength="500" placeholder="用途、使用人等" />
      </Field>
    </template>

    <template v-else-if="tab === 'network'">
      <Field label="谁可以打开" group span>
        <RadioGroup v-model="form.scope" :options="SCOPES" />
      </Field>
      <Field label="网页端口" required :error="errors.httpPort">
        <TextInput v-model="form.httpPort" type="number" :invalid="!!errors.httpPort" />
      </Field>
      <Field label="HTTPS 端口" :error="errors.httpsPort" hint="局域网设备需要 HTTPS 才能用剪贴板和麦克风">
        <TextInput v-model="form.httpsPort" type="number" placeholder="不开放" :invalid="!!errors.httpsPort" />
      </Field>
      <Field label="上网方式" group span :hint="form.proxyType === 'direct' ? '桌面直接使用本机网络，网站会看到本机的公网 IP。' : '桌面的全部流量都经过这个代理。'">
        <Segmented v-model="form.proxyType" label="代理类型" :options="PROXIES" />
      </Field>
      <template v-if="form.proxyType !== 'direct'">
        <Field label="代理地址" required :error="errors.proxyHost" hint="代理在本机时填 host.docker.internal">
          <TextInput v-model="form.proxyHost" :invalid="!!errors.proxyHost" />
        </Field>
        <Field label="代理端口" required :error="errors.proxyPort">
          <TextInput v-model="form.proxyPort" type="number" :invalid="!!errors.proxyPort" />
        </Field>
        <Field label="代理账号">
          <TextInput v-model="form.proxyUsername" autocomplete="off" placeholder="不需要时留空" />
        </Field>
        <Field label="代理密码" :hint="row?.proxyPasswordSet ? '已设置，留空表示不修改' : undefined">
          <TextInput v-model="form.proxyPassword" type="password" autocomplete="new-password" :disabled="form.clearProxyPassword" :placeholder="row?.proxyPasswordSet ? '不修改' : '不需要时留空'" />
        </Field>
        <Field v-if="row?.proxyPasswordSet" group span>
          <Switch v-model="form.clearProxyPassword" label="清除已保存的代理密码" />
        </Field>
      </template>
      <Field label="访问宿主机" group span hint="关闭时，桌面里的程序连不到这台电脑和局域网里的其他服务，更安全。使用 hostrun 等功能时需要打开。">
        <Switch v-model="form.hostAccess" :label="form.hostAccess ? '允许访问宿主机和局域网' : '已隔离'" />
      </Field>
      <Field label="允许的网页来源" span :error="errors.allowedOrigins" hint="仅在通过反向代理或域名访问时填写，如 https://desk.example.com；多个用逗号分隔">
        <TextInput v-model="form.allowedOrigins" placeholder="自动" />
      </Field>
    </template>

    <template v-else>
      <Field label="显示缩放" group>
        <Segmented v-model="form.scale" label="显示缩放" :options="SCALES" />
      </Field>
      <Field label="页面标题" required :error="errors.pageTitle" hint="浏览器标签页上显示，桌面里也能看到">
        <TextInput v-model="form.pageTitle" :maxlength="50" :invalid="!!errors.pageTitle" />
      </Field>
      <Field label="设备转发" group span hint="打开后，桌面里的程序用到设备时，浏览器会先询问你是否允许。">
        <div class="desk-switches">
          <Switch v-model="form.microphone" label="麦克风" />
          <Switch v-model="form.webcam" label="摄像头" />
        </div>
      </Field>
      <p class="desk-hint span-2">以下目录填数据卷名时存在 Docker 内部；填宿主机目录（如 D:/desktop/code）时与这台电脑共享，桌面可以读写其中的文件。{{ editing ? '更换位置不会搬移原来的数据。' : '留空自动创建数据卷。' }}</p>
      <Field v-for="item in SOURCES" :key="item.key" :label="item.label" :error="errors[item.key]" :hint="item.hint">
        <TextInput v-model="form[item.key]" :placeholder="editing ? '' : '自动创建数据卷'" :invalid="!!errors[item.key]" />
      </Field>
    </template>

    <Field v-if="!editing || running" group span>
      <Switch v-model="form.apply" :label="editing ? '改动需要重启才能生效时，保存后立即重启桌面' : '创建后立即启动'" />
    </Field>
  </FormDialog>
</template>
