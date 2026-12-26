<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Button from '@/components/ui/Button.vue'
import EmptyState from '@/components/ui/EmptyState.vue'

/* 后端重启或网络中断时的落脚页：登录仍然有效，恢复后自动回到原来的页面。 */
const RETRY_INTERVAL = 5000
const route = useRoute()
const router = useRouter()

function retry() {
  const target = route.query.redirect
  // 只接受站内地址
  router.replace(typeof target === 'string' && target.startsWith('/') && !target.startsWith('//') ? target : '/')
}

let timer = 0
onMounted(() => { timer = window.setInterval(retry, RETRY_INTERVAL) })
onBeforeUnmount(() => window.clearInterval(timer))
</script>

<template>
  <main class="page" style="display: grid; min-height: 100dvh; place-items: center">
    <div class="m-surface panel" style="width: min(480px, 100%); padding: 48px 16px" role="status">
      <EmptyState title="服务暂时不可用" desc="后台可能正在重启。恢复后会自动回到刚才的页面，不需要重新登录。" icon="refresh">
        <Button variant="primary" icon="refresh" style="margin-top: 8px" @click="retry">立即重试</Button>
      </EmptyState>
    </div>
  </main>
</template>
