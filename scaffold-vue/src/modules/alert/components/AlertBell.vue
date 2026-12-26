<script setup lang="ts">
import { useRouter } from 'vue-router'
import Icon from '@/components/Icon.vue'
import { hasPermission } from '@/directives/permission'
import { openCount, useOpenAlerts } from '../open'

/* 顶栏的铃铛：有没有恢复的故障时显示数量，点开进入告警页。 */
const router = useRouter()
useOpenAlerts()
</script>

<template>
  <button
    v-if="hasPermission('alert:record:list')"
    type="button"
    :class="['icon-btn', 'alert-bell', openCount && 'is-danger']"
    :title="openCount ? `${openCount} 个故障还没有恢复` : '没有故障'"
    :aria-label="openCount ? `故障告警，${openCount} 个还没有恢复` : '故障告警'"
    @click="router.push('/monitor/alert')"
  >
    <Icon name="bell" :size="17" />
    <span v-if="openCount" class="alert-bell-count tnum" aria-hidden="true">{{ openCount > 99 ? '99+' : openCount }}</span>
  </button>
</template>

<style scoped>
.alert-bell { position: relative; }
.alert-bell.is-danger { color: var(--red-text); }
.alert-bell-count {
  position: absolute; top: 1px; right: 1px; min-width: 15px; height: 15px; padding: 0 4px;
  border-radius: 8px; background: var(--red); color: #fff; font-size: 10px; font-weight: 700; line-height: 15px; text-align: center;
}
</style>
