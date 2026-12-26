<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRouter } from 'vue-router'
import Icon from '@/components/Icon.vue'
import { Button, EmptyState } from '@/components/ui'
import AppearanceDialog from '@/components/layout/AppearanceDialog.vue'
import PasswordDialog from '@/components/layout/PasswordDialog.vue'
import UserMenu from '@/components/layout/UserMenu.vue'
import MyDesktopCard from '@/modules/desktop/components/MyDesktopCard.vue'
import { myDesktopApi, type DesktopStatus, type MyDesktopSnapshot } from '@/modules/desktop/api'
import { useLiveStream } from '@/modules/desktop/live'
import { currentUser, logout, navGroups, pathOf } from '@/composables/auth'
import { confirm } from '@/composables/confirm'
import { hasPermission } from '@/directives/permission'
import { APP } from '@/data'
import '@/modules/desktop/desktop.css'
import './portal.css'

/* 「我的桌面」：使用人登录后的页面，只有分配给自己的桌面。 */
const router = useRouter()
const snapshot = shallowRef<MyDesktopSnapshot | null>(null)
const now = ref(Date.now())
const { link } = useLiveStream<MyDesktopSnapshot>(myDesktopApi.stream, (next) => {
  snapshot.value = next
  now.value = Date.now()
})
let clock = 0
onMounted(() => { clock = window.setInterval(() => { now.value = Date.now() }, 10_000) })
onBeforeUnmount(() => window.clearInterval(clock))

const desktops = computed(() => snapshot.value?.desktops ?? [])
const countOf = (status: DesktopStatus) => desktops.value.filter(item => item.status === status).length
const summary = computed(() => {
  if (!snapshot.value) return '正在读取桌面状态'
  if (!desktops.value.length) return `当前账号：${currentUser.value?.username ?? ''}`
  const parts = [countOf('running') && `${countOf('running')} 台正在运行`, countOf('starting') && `${countOf('starting')} 台正在启动`].filter(Boolean)
  return `共 ${desktops.value.length} 台，${parts.join('，') || '都没有运行'}`
})

/* 管理员也可以使用自己的桌面，从这里回后台 */
const consolePath = computed(() => navGroups.value[0]?.items[0]?.path ?? null)
const managePath = computed(() => (hasPermission('desktop:instance:assign') ? pathOf('desktop/instance/index') : null))

const appearanceOpen = ref(false)
const passwordOpen = ref(false)

async function onAccountAction(name: 'appearance' | 'password' | 'logout') {
  if (name === 'appearance') appearanceOpen.value = true
  else if (name === 'password') passwordOpen.value = true
  else if (await confirm({ title: '退出登录', message: '退出后，正在运行的桌面不受影响。', confirmText: '退出' })) await leave('/')
}

async function leave(to: string) {
  const task = logout()
  await router.replace(to)
  await task
}
</script>

<template>
  <div class="my">
    <header class="my-nav m-rail">
      <RouterLink to="/portal" class="portal-brand" aria-label="门户首页">
        <span class="brand-mark" aria-hidden="true"><span class="brand-dot" /></span>
        <span class="brand-name">{{ APP.name }}</span>
      </RouterLink>
      <span class="spacer" />
      <Button v-if="consolePath" variant="ghost" size="sm" icon="gear" @click="router.push(consolePath)">管理后台</Button>
      <UserMenu @action="onAccountAction" />
    </header>

    <main class="my-main">
      <div class="my-head">
        <div>
          <h1 class="page-title">我的桌面</h1>
          <p class="page-desc">{{ summary }}</p>
        </div>
        <RouterLink v-if="desktops.length" to="/portal#faq" class="my-help"><Icon name="info" :size="15" />打不开时怎么办</RouterLink>
      </div>

      <p v-if="link === 'offline'" class="desk-banner is-danger" role="alert"><Icon name="alert" :size="16" /><span>与后台的连接断开了，正在重连。下面的状态可能不是最新的，已经打开的桌面不受影响。</span></p>
      <p v-else-if="snapshot && !snapshot.available" class="desk-banner is-danger" role="alert"><Icon name="alert" :size="16" /><span>暂时读不到桌面的状态，恢复后会自动更新。一直这样时，请联系管理员。</span></p>

      <div v-if="desktops.length" :class="['my-grid', { 'is-single': desktops.length === 1 }]">
        <MyDesktopCard v-for="item in desktops" :key="item.id" :desktop="item" :now="now" />
      </div>
      <div v-else-if="snapshot" class="panel m-surface my-empty">
        <EmptyState
          icon="monitor"
          title="还没有分配给你的桌面"
          :desc="managePath ? '在后台编辑桌面，把自己加为「使用人」，它就会出现在这里。' : `请把账号 ${currentUser?.username ?? ''} 告诉管理员，由管理员给你分配。`"
        >
          <Button v-if="managePath" variant="primary" icon="monitor" style="margin-top: 14px" @click="router.push(managePath)">去分配桌面</Button>
        </EmptyState>
      </div>
      <div v-else-if="link !== 'offline'" class="my-grid" aria-busy="true"><span v-for="i in 2" :key="i" class="skeleton desk-skeleton" /></div>
    </main>

    <AppearanceDialog :open="appearanceOpen" @close="appearanceOpen = false" />
    <PasswordDialog :open="passwordOpen" @close="passwordOpen = false" @changed="leave('/login')" />
  </div>
</template>
