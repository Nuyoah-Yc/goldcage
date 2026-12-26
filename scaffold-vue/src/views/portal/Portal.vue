<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import Icon from '@/components/Icon.vue'
import { Button } from '@/components/ui'
import StatusBadge from '@/modules/desktop/components/StatusBadge.vue'
import type { DesktopStatus } from '@/modules/desktop/api'
import { portalApi } from '@/api'
import { authed } from '@/composables/auth'
import { prefersReducedMotion, revealPage } from '@/composables/motion'
import { APP } from '@/data'
import screenshot from '@/assets/desktop.jpg'
import './portal.css'

/* 门户首页：给没有登录的人看，说明这是什么、怎么用、遇到问题怎么办。 */
const router = useRouter()
const root = ref<HTMLElement | null>(null)

const SECTIONS = [
  { id: 'features', label: '特点' },
  { id: 'steps', label: '怎么用' },
  { id: 'faq', label: '常见问题' },
]
const APPS = ['Claude', 'Claude Code', 'Codex', 'Antigravity', 'Gemini', 'Chrome']
const FEATURES = [
  { icon: 'activity', title: '关掉网页，程序继续跑', desc: '任务在桌面里执行，不依赖你的浏览器。合上电脑，换一台设备登录，接着看结果。' },
  { icon: 'shield', title: '读不到你电脑里的文件', desc: '桌面和你的电脑是分开的，里面的程序只能碰到桌面自己的文件。' },
  { icon: 'database', title: '重启后，文件都还在', desc: '文件、浏览器资料和登录状态单独保存，重启和更新都不会清掉。' },
  { icon: 'upload', title: '输入和传文件都照常', desc: '中文直接用你自己的输入法。传文件时，打开桌面左侧边栏里的「文件」。' },
]
const STEPS: Array<{ title: string; desc: string; status?: DesktopStatus }> = [
  { title: '登录', desc: '用管理员给你的账号登录，就能看到分配给你的桌面。' },
  { title: '启动', desc: '桌面没有运行时，点「启动」。第一次要安装工具，通常需要几分钟，之后会快很多。', status: 'starting' },
  { title: '打开', desc: '点「打开桌面」，新标签页里就是完整的桌面，不用再输密码。', status: 'running' },
]
const FAQ = [
  { q: '怎么得到账号？', a: '账号由管理员创建，这里没有开放注册。忘记密码时，也请管理员重置。' },
  { q: '打开桌面时，浏览器提示连接不安全？', a: '这里用的是自己签发的证书，浏览器不认识它，所以会提醒一次。确认地址就是你平时用的这个，再选择继续访问，之后不会反复提示。' },
  { q: '提示这台桌面只能在本机打开？', a: '管理员还没有允许其他设备访问它。请管理员编辑这台桌面，把「谁可以打开」改为局域网，再重启桌面。' },
  { q: '关掉网页或电脑，桌面会停吗？', a: '不会。只有点了「停止」或「重启」，桌面里的程序才会关闭，操作前请先保存。' },
  { q: '画面不动，或者点了没反应？', a: '先刷新桌面网页。还是不行时，回到「我的桌面」点「重启」，没有保存的内容会丢失。' },
  { q: '能用麦克风和摄像头吗？', a: '可以。在桌面左侧边栏里打开，浏览器会先询问你是否允许。' },
]

const online = ref<boolean | null>(null)
async function probe() {
  try {
    online.value = (await portalApi.health()).status === 'UP'
  } catch {
    online.value = false
  }
}

function jump(id: string) {
  root.value?.querySelector(`#${id}`)?.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth' })
}

onMounted(async () => {
  probe()
  revealPage(root.value)
  await nextTick()
  const id = router.currentRoute.value.hash.slice(1)
  if (SECTIONS.some(section => section.id === id)) root.value?.querySelector(`#${id}`)?.scrollIntoView()
})
</script>

<template>
  <div ref="root" class="portal">
    <section class="portal-hero">
      <div class="canvas-grid" aria-hidden="true" />
      <div class="canvas-glow" aria-hidden="true" />

      <header class="portal-nav">
        <RouterLink to="/portal" class="portal-brand">
          <span class="brand-mark" aria-hidden="true"><span class="brand-dot" /></span>
          <span class="brand-name">{{ APP.name }}</span>
        </RouterLink>
        <nav aria-label="页内导航">
          <a v-for="item in SECTIONS" :key="item.id" :href="`#${item.id}`" @click.prevent="jump(item.id)">{{ item.label }}</a>
        </nav>
        <Button variant="secondary" class="portal-signin" @click="router.push(authed ? '/my' : '/login')">{{ authed ? '我的桌面' : '登录' }}</Button>
      </header>

      <div class="portal-lead">
        <div class="portal-copy">
          <h1 class="reveal">你的远程桌面，<br>打开浏览器就能用</h1>
          <p class="reveal">一台装好 AI 编程工具的 Linux 桌面，一直在另一台电脑上运行。不用安装客户端，登录就能接着用。</p>
          <div class="portal-cta reveal">
            <Button variant="primary" icon="monitor" @click="router.push('/my')">进入我的桌面</Button>
            <Button variant="ghost" @click="jump('steps')">先看怎么用</Button>
          </div>
          <p v-if="online !== null" :class="['portal-health', 'reveal', { 'is-ok': online }]" role="status">{{ online ? '服务正常' : '服务暂时连不上，请稍后再试' }}</p>
        </div>

        <figure class="portal-window reveal">
          <div class="portal-window-bar" aria-hidden="true">
            <span class="portal-tab"><Icon name="monitor" :size="13" />我的桌面</span>
          </div>
          <img :src="screenshot" width="1600" height="900" alt="在浏览器里打开的 Linux 桌面，图标有 Claude、Codex、Antigravity、Gemini 和 Chrome">
        </figure>
      </div>
    </section>

    <main>
      <section id="features" class="portal-section">
        <h2>工具装好了，随时接着用</h2>
        <div class="portal-features">
          <article class="portal-apps">
            <h3>AI 编程工具已经装好</h3>
            <p>登录自己的账号就能开始，写代码、执行命令、操作浏览器都在桌面里完成。</p>
            <ul><li v-for="app in APPS" :key="app">{{ app }}</li></ul>
          </article>
          <article v-for="item in FEATURES" :key="item.title" class="portal-feature m-surface">
            <Icon :name="item.icon" :size="20" />
            <h3>{{ item.title }}</h3>
            <p>{{ item.desc }}</p>
          </article>
        </div>
      </section>

      <section id="steps" class="portal-section">
        <h2>三步开始使用</h2>
        <ol class="portal-steps">
          <li v-for="(step, index) in STEPS" :key="step.title">
            <div class="portal-step-head"><span class="tnum">{{ index + 1 }}</span><StatusBadge v-if="step.status" :status="step.status" /></div>
            <h3>{{ step.title }}</h3>
            <p>{{ step.desc }}</p>
          </li>
        </ol>
      </section>

      <section id="faq" class="portal-section portal-faq">
        <h2>常见问题</h2>
        <div>
          <details v-for="item in FAQ" :key="item.q">
            <summary>{{ item.q }}<Icon name="plus" :size="16" /></summary>
            <p>{{ item.a }}</p>
          </details>
        </div>
      </section>
    </main>

    <footer class="portal-foot">
      <span>{{ APP.copyright }}</span>
      <RouterLink to="/login">登录</RouterLink>
    </footer>
  </div>
</template>
