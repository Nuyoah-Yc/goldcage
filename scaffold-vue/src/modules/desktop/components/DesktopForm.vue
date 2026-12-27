<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import Icon from '@/components/Icon.vue'
import { Button, Field, RadioGroup, Segmented, Select, Switch, TextInput, type SelectOption } from '@/components/ui'
import { FormDialog } from '@/components/business'
import { pushToast, toastError } from '@/composables/toast'
import { hasPermission } from '@/directives/permission'
import { pattern, range, required, validate, type Rule } from '@/utils/validate'
import { desktopApi, type DesktopOptions, type DesktopRow, type DesktopWriteRequest, type ProxyType, type SubscriptionView } from '../api'
import { nodeOptions } from '../utils/format'
import SubscriptionStatus from './SubscriptionStatus.vue'

const props = defineProps<{
  open: boolean
  /** 为空表示新增 */
  row: DesktopRow | null
  running: boolean
  /** 正在运行的桌面用的就是已保存的配置，没有等待重启的修改 */
  applied: boolean
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'saved'): void }>()

type Tab = 'basic' | 'network' | 'display'
const TABS = [{ label: '基本设置', value: 'basic' as Tab }, { label: '访问与网络', value: 'network' as Tab }, { label: '显示与设备', value: 'display' as Tab }]
type Mode = 'subscription' | 'upstream' | 'direct'
const MODES = [{ label: '订阅', value: 'subscription' as Mode }, { label: '上游代理', value: 'upstream' as Mode }, { label: '直连', value: 'direct' as Mode }]
const MODE_HINTS: Record<Mode, string> = {
  subscription: '桌面的全部流量都经过订阅里的节点，每台桌面的订阅互不影响。',
  upstream: '桌面的全部流量都经过这个代理。',
  direct: '桌面直接使用本机网络，网站会看到本机的公网 IP。',
}
const PROTOCOLS = [{ label: 'SOCKS5', value: 'socks5' as ProxyType }, { label: 'HTTP', value: 'http' as ProxyType }]
const SCOPES = [
  { label: '仅本机', value: 'local', desc: '只能在运行 Docker 的这台电脑上打开。' },
  { label: '局域网', value: 'lan', desc: '同一网络的其他设备也能用 HTTPS 打开。证书是自签名的，浏览器首次会提示不安全，确认后继续即可。' },
]
const SCALES = [{ label: '1 倍 · 普通屏', value: 1 }, { label: '2 倍 · 高分屏', value: 2 }]

const emptyForm = () => ({
  name: '', remark: '', hostname: '', timezone: '', hardwareKey: '', pageTitle: 'Desktop', scale: 1,
  memoryGb: 6 as number | null, cpuLimit: null as number | null,
  scope: 'local', allowedOrigins: '',
  loginUser: 'desktop', loginPassword: '',
  proxyType: 'socks5' as ProxyType, proxyHost: '', proxyPort: null as number | null, proxyUsername: '', proxyPassword: '',
  clearProxyPassword: false, subscriptionUrl: '', proxyNode: '', hostAccess: false, microphone: false, webcam: false,
  userIds: [] as Array<string | number>,
  /** 空字符串表示不加入 */
  networkId: '',
  /** 继续使用保留的数据，0 表示全新开始 */
  retained: 0,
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

const dataOptions = computed<SelectOption[]>(() => [
  { label: '全新开始', value: 0 },
  ...(options.value?.retained ?? []).map(item => ({ label: `继续使用「${item.name}」保留的数据`, value: item.id })),
])

const hardwareOptions = computed<SelectOption[]>(() => {
  const listed = (options.value?.hardware ?? []).map(item => ({ label: item.key, value: item.key, hint: item.name }))
  // 选项还没加载，或引用的参数已不存在时，也要显示原来的标识
  const saved = props.row?.hardwareKey
  const other = saved && !listed.some(item => item.value === saved) ? [{ label: options.value ? `${saved}（参数不存在）` : saved, value: saved }] : []
  return [{ label: '默认', value: '', hint: '不使用硬件配置' }, ...other, ...listed]
})

/* ── 使用人 ── */
const assignable = computed(() => hasPermission('desktop:instance:assign'))
const userOptions = computed<SelectOption[]>(() => {
  const listed = (options.value?.users ?? []).map(user => ({ label: user.nickname || user.username, value: user.id, hint: user.username }))
  // 已停用或不在自己管理范围内的人也要显示出来，才能看到并移除
  const others = (props.row?.users ?? []).filter(user => !listed.some(item => item.value === user.userId))
    .map(user => ({ label: `${user.nickname || user.username}${user.active ? '' : '（已停用）'}`, value: user.userId, hint: user.username }))
  return [...others, ...listed]
})
/* ── 虚拟网络 ── */
const networkOptions = computed<SelectOption[]>(() => {
  const listed = (options.value?.networks ?? []).map(item => ({ label: item.name, value: item.id, hint: item.subnet ?? undefined }))
  const current = props.row?.networkId
  // 服务不可用或网络已被删除时，也要如实显示现在的设置
  if (current && options.value && !listed.some(item => item.value === current)) listed.unshift({ label: options.value.networks ? '原来的网络（已不存在）' : '保持现在的网络', value: current, hint: current })
  return [{ label: '不加入', value: '' }, ...listed]
})
const networkHint = computed(() => {
  if (options.value && !options.value.networks) return '虚拟网络没有启用，或者暂时连不上，现在不能加入新的网络。原因见「虚拟网络」菜单'
  if (options.value && !options.value.networks?.length) return '还没有虚拟网络。在「虚拟网络」菜单里新建后，这里就可以选择'
  if (!form.networkId) return '加入后，装了 ZeroTier 的设备在任何地方都能打开这台桌面'
  // 接入后还没重建过的桌面不在自己的网络里，重启时才会重建
  const effect = !editing.value ? '' : props.row?.composeProject ? '。这台桌面是接入的，重启后才会加入' : '。保存后立即生效，不用重启'
  return `网络里的设备在任何地方都能打开这台桌面，仍然要输入登录密码${effect}`
})
const usersBefore = computed(() => (props.row?.users ?? []).map(user => user.userId))
const usersChanged = computed(() => form.userIds.length !== usersBefore.value.length || usersBefore.value.some(id => !form.userIds.includes(id)))
const usersHint = computed(() => {
  if (usersBefore.value.some(id => !form.userIds.includes(id))) return '移除使用人会更换桌面的登录密码，重启桌面后生效，之后对方就打不开了'
  if (form.userIds.length && form.scope === 'local' && !form.networkId) return '这台桌面现在只能在本机打开。使用人要从其他设备打开时，请在「访问与网络」里改为局域网，或者加入虚拟网络'
  return '对方登录后，在「我的桌面」里打开、启动和停止这台桌面，看不到后台菜单'
})
const zones = ((Intl as unknown as { supportedValuesOf?: (key: string) => string[] }).supportedValuesOf?.('timeZone') ?? ['America/New_York', 'America/Los_Angeles', 'Asia/Shanghai'])

/* ── 上网方式 ── */
const isUpstream = (type: ProxyType) => type === 'socks5' || type === 'http'
/** 切到别的方式再切回来时，仍是原来的协议 */
const protocol = ref<ProxyType>('socks5')
watch(() => form.proxyType, (type) => { if (isUpstream(type)) protocol.value = type })
const mode = computed<Mode>({
  get: () => (isUpstream(form.proxyType) ? 'upstream' : form.proxyType as Mode),
  set: (value) => { form.proxyType = value === 'upstream' ? protocol.value : value },
})

/** 只在选了对应的上网方式时检查 */
const whenMode = (wanted: Mode, rule: Rule): Rule => value => (mode.value === wanted ? rule(value) : undefined)

/* ── 订阅：保存之前先读取节点 ── */
const typedUrl = computed(() => form.subscriptionUrl.trim())
/** 已保存的订阅和新填写的订阅分开记，清空输入框就回到已保存的 */
const savedView = ref<SubscriptionView | null>(null)
const typedView = ref<SubscriptionView | null>(null)
const subscription = computed(() => (typedUrl.value ? typedView.value : savedView.value))
const reading = ref(false)
const readError = ref('')
const nodes = computed(() => nodeOptions(subscription.value?.nodes ?? [], form.proxyNode))
let readId = 0

const urlRules = computed<Rule[]>(() => [
  whenMode('subscription', value => (props.row?.subscriptionHost ? undefined : required('请填写订阅链接')(value))),
  whenMode('subscription', pattern(/^\s*https:\/\/[^\s]+\s*$/, '订阅链接要以 https:// 开头')),
])

watch(typedUrl, () => {
  readId += 1
  reading.value = false
  readError.value = ''
  typedView.value = null
  // 换了订阅，原来的节点多半不存在了
  form.proxyNode = typedUrl.value ? '' : props.row?.proxyNode ?? ''
}, { flush: 'sync' })

async function readNodes(load: () => Promise<SubscriptionView | null>, quiet = false) {
  const current = ++readId
  const target = typedUrl.value ? typedView : savedView
  reading.value = true
  readError.value = ''
  try {
    const view = await load()
    if (current === readId) target.value = view
  } catch (error) {
    if (current === readId && !quiet) readError.value = error instanceof Error ? error.message : '节点读取失败'
  } finally {
    if (current === readId) reading.value = false
  }
}

function preview() {
  const { subscriptionUrl } = validate({ ...form }, { subscriptionUrl: urlRules.value })
  errors.value = { ...errors.value, subscriptionUrl }
  if (!subscriptionUrl) readNodes(() => desktopApi.previewSubscription({ url: typedUrl.value || undefined, id: props.row?.id }))
}

let loadId = 0
watch(() => props.open, async (open) => {
  if (!open) return
  const current = ++loadId
  Object.assign(form, emptyForm())
  errors.value = {}
  tab.value = 'basic'
  options.value = null
  readId += 1
  protocol.value = 'socks5'
  savedView.value = null
  typedView.value = null
  reading.value = false
  readError.value = ''
  const row = props.row
  if (row) {
    Object.assign(form, {
      name: row.name, remark: row.remark ?? '', hostname: row.hostname, timezone: row.timezone, pageTitle: row.pageTitle, scale: row.scale,
      hardwareKey: row.hardwareKey ?? '',
      memoryGb: row.memoryMb / 1024, cpuLimit: row.cpuLimit, scope: row.lanAccess ? 'lan' : 'local',
      allowedOrigins: row.allowedOrigins ?? '', loginUser: row.loginUser, proxyType: row.proxyType, proxyHost: row.proxyHost ?? '', proxyPort: row.proxyPort,
      proxyUsername: row.proxyUsername ?? '', proxyNode: row.proxyNode ?? '', hostAccess: row.hostAccess, microphone: row.microphone, webcam: row.webcam,
      userIds: [...usersBefore.value], networkId: row.networkId ?? '',
    })
    // 正在运行的桌面随时知道各节点的延迟，不用再点「读取节点」
    if (row.proxyType === 'subscription' && props.running && props.applied) readNodes(() => desktopApi.subscription(row.id), true)
  }
  try {
    const data = await desktopApi.options()
    if (current !== loadId) return
    options.value = data
    if (row) return
    const { memoryMb, proxyHost, networkId, ...rest } = data.defaults
    Object.assign(form, rest, { proxyHost: proxyHost ?? '', networkId: networkId ?? '', memoryGb: memoryMb / 1024 })
  } catch (error) {
    if (current === loadId) toastError(error, '可选项加载失败')
  }
})

const TAB_OF: Partial<Record<keyof Form, Tab>> = {
  allowedOrigins: 'network', proxyHost: 'network', proxyPort: 'network', subscriptionUrl: 'network',
  pageTitle: 'display',
}

function check() {
  errors.value = validate({ ...form }, {
    name: [required('请输入桌面名称')],
    hostname: [pattern(/^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/, '只能使用字母、数字和连字符')],
    timezone: [required('请选择时区')],
    memoryGb: [required('请输入内存上限'), range(2, 1024, '内存上限不能低于 2 GB')],
    cpuLimit: [range(0.5, 512, 'CPU 上限不能低于 0.5 核')],
    loginUser: [required('请输入登录账号'), pattern(/^[A-Za-z0-9._-]{1,32}$/, '只能使用英文字母、数字和 . _ -')],
    loginPassword: [pattern(/^[A-Za-z0-9._~-]{16,128}$/, '至少 16 位，只能使用英文字母、数字和 . _ ~ -')],
    subscriptionUrl: urlRules.value,
    proxyHost: [whenMode('upstream', required('请输入代理地址')), whenMode('upstream', pattern(/^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$/, '填写 IP 或域名，不带协议和端口'))],
    proxyPort: [whenMode('upstream', required('请输入代理端口')), whenMode('upstream', range(1, 65535, '端口要在 1 到 65535 之间'))],
    pageTitle: [required('请输入页面标题')],
  })
  const [first] = Object.keys(errors.value) as (keyof Form)[]
  // 出错的字段可能在另一页，先切过去
  if (first && !(Object.keys(errors.value) as (keyof Form)[]).some(key => (TAB_OF[key] ?? 'basic') === tab.value)) tab.value = TAB_OF[first] ?? 'basic'
  return !first
}

function payload(): DesktopWriteRequest {
  const { memoryGb, scope, clearProxyPassword, apply, retained, proxyPassword, cpuLimit, proxyPort, proxyHost, subscriptionUrl, proxyNode, userIds, hardwareKey, ...rest } = form
  const upstream = mode.value === 'upstream'
  const subscribed = mode.value === 'subscription'
  return {
    ...rest,
    ...(hardwareKey === (props.row?.hardwareKey ?? '') ? {} : { hardwareKey }),
    memoryMb: Math.round(Number(memoryGb) * 1024),
    cpuLimit: cpuLimit ?? 0,
    lanAccess: scope === 'lan',
    proxyHost: upstream ? proxyHost : undefined,
    proxyPort: upstream ? proxyPort ?? undefined : undefined,
    subscriptionUrl: subscribed ? subscriptionUrl.trim() || undefined : undefined,
    proxyNode: subscribed ? proxyNode : undefined,
    // 不修改时不传，后端保持原密码
    proxyPassword: clearProxyPassword ? '' : proxyPassword || undefined,
    userIds: usersChanged.value ? userIds.map(Number) : undefined,
    ...(editing.value ? {} : { start: apply, retained: retained || undefined }),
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
      <p v-if="options && !options.image.available" class="desk-note is-danger span-2"><Icon name="alert" :size="14" /><span>本机还没有桌面镜像 {{ options.image.name }}，请先在项目目录执行 docker build -t {{ options.image.name }} desktop</span></p>
      <Field label="桌面名称" required span :error="errors.name">
        <TextInput v-model="form.name" placeholder="如：设计组 01" :maxlength="50" :invalid="!!errors.name" />
      </Field>
      <Field v-if="assignable" label="使用人" group span :hint="usersHint">
        <Select v-model:selected="form.userIds" :options="userOptions" placeholder="暂不分配" filterable clearable empty-text="没有可以分配的账号" />
      </Field>
      <Field v-if="!editing && options?.retained.length" label="数据" group span hint="删除桌面时选择保留的登录状态和文件，可以接着使用">
        <Select v-model="form.retained" :options="dataOptions" />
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
      <Field label="硬件配置标识" group span hint="在「参数配置」中导入后可以选择。重启后，桌面程序可读取 /etc/goldcage/hardware.json，也可在终端运行 box-hardware 查看。">
        <Select v-model="form.hardwareKey" :options="hardwareOptions" filterable />
      </Field>
      <Field label="备注" span>
        <TextInput v-model="form.remark" multiline :rows="2" :maxlength="500" placeholder="只有管理员能看到" />
      </Field>
    </template>

    <template v-else-if="tab === 'network'">
      <Field label="谁可以打开" group span>
        <RadioGroup v-model="form.scope" :options="SCOPES" />
      </Field>
      <Field label="虚拟网络" group span :hint="networkHint">
        <Select v-model="form.networkId" :options="networkOptions" />
      </Field>
      <Field label="上网方式" group span :hint="MODE_HINTS[mode]">
        <Segmented v-model="mode" label="上网方式" :options="MODES" />
      </Field>
      <template v-if="mode === 'subscription'">
        <Field label="订阅链接" required span :error="errors.subscriptionUrl" :hint="row?.subscriptionHost ? `已保存 ${row.subscriptionHost} 的链接，留空表示不修改` : '从机场复制的 Clash 或 V2Ray 订阅'">
          <div class="desk-sub-link">
            <TextInput v-model="form.subscriptionUrl" autocomplete="off" :maxlength="2048" :placeholder="row?.subscriptionHost ? '不修改' : 'https://'" :invalid="!!errors.subscriptionUrl" @keydown.enter.prevent="preview" />
            <Button icon="refresh" :loading="reading" @click="preview">{{ reading ? '正在读取' : subscription ? '重新读取' : '读取节点' }}</Button>
          </div>
        </Field>
        <Field label="节点" group span :hint="editing && running ? '只换节点时立即生效，不用重启桌面' : '节点断开时，自动选择会换到其他可用的节点'">
          <Select v-model="form.proxyNode" :options="nodes" filterable empty-text="没有匹配的节点" />
        </Field>
        <p v-if="readError" class="desk-note is-danger span-2" role="alert"><Icon name="alert" :size="14" /><span>{{ readError }}</span></p>
        <p v-else-if="reading" class="desk-note is-busy span-2" role="status"><span class="spinner" aria-hidden="true" /><span>正在读取订阅并测试各节点的延迟，最长约一分钟</span></p>
        <SubscriptionStatus v-else-if="subscription" class="span-2" :view="subscription" />
      </template>
      <template v-else-if="mode === 'upstream'">
        <Field label="代理协议" group span>
          <Segmented v-model="form.proxyType" label="代理协议" :options="PROTOCOLS" />
        </Field>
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
    </template>

    <Field v-if="!editing || running" group span>
      <Switch v-model="form.apply" :label="editing ? '改动需要重启才能生效时，保存后立即重启桌面' : '创建后立即启动'" />
    </Field>
  </FormDialog>
</template>
