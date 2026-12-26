<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import Icon from '@/components/Icon.vue'
import IconButton from '@/components/ui/IconButton.vue'
import AlertBell from '@/modules/alert/components/AlertBell.vue'
import UserMenu from './UserMenu.vue'

const emit = defineEmits<{
  (e: 'toggle-rail'): void
  (e: 'command'): void
  (e: 'account', name: 'appearance' | 'password' | 'logout'): void
}>()

const route = useRoute()
const crumbs = computed(() => (route.meta.crumbs as string[] | undefined) ?? [])
const title = computed(() => route.meta.title as string | undefined)
const isMac = /Mac|iPhone|iPad/.test(navigator.platform)
const LINKS = [{ label: '我的桌面', icon: 'monitor', to: '/my' }]
</script>

<template>
  <header class="topbar">
    <IconButton name="sidebar" label="切换导航" @click="emit('toggle-rail')" />
    <div class="crumbs" aria-label="当前位置">
      <template v-for="(crumb, i) in crumbs" :key="i"><span>{{ crumb }}</span><Icon class="crumb-sep" name="chevronRight" :size="12" /></template>
      <span class="crumb-current">{{ title }}</span>
    </div>
    <div class="spacer" />
    <button type="button" class="cmd-trigger m-pill" aria-label="搜索菜单" @click="emit('command')">
      <Icon name="search" :size="15" />
      <span class="cmd-text">搜索菜单</span>
      <span class="kbd">{{ isMac ? '⌘' : 'Ctrl' }} K</span>
    </button>
    <AlertBell />
    <IconButton name="contrast" label="外观设置" @click="emit('account', 'appearance')" />
    <UserMenu :links="LINKS" @action="emit('account', $event)" />
  </header>
</template>
