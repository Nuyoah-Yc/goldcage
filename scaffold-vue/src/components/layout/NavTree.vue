<script setup lang="ts">
import Icon from '@/components/Icon.vue'
import { appearance } from '@/composables/appearance'
import type { NavBranch, NavNode } from '@/data'
import { isBranch, leavesOf } from '@/utils/nav'

/* 侧栏导航节点：页面直接跳转，下级目录可展开；递归渲染，层级只影响缩进。 */
const props = withDefaults(defineProps<{
  nodes: NavNode[]
  activeKey: string
  /** 已展开的下级目录 */
  opened: Set<string>
  depth?: number
}>(), { depth: 0 })
const emit = defineEmits<{ (e: 'go', path: string): void; (e: 'toggle', key: string): void }>()

/** 收起时由目录代替其中的当前页高亮 */
const holdsActive = (node: NavBranch) => !props.opened.has(node.key) && leavesOf(node.children).some(leaf => leaf.key === props.activeKey)
</script>

<template>
  <div class="nav-list" :style="{ '--nav-depth': depth }">
    <template v-for="node in nodes" :key="node.key">
      <template v-if="isBranch(node)">
        <button
          type="button"
          :class="['nav-item', holdsActive(node) && 'is-active']"
          :aria-expanded="opened.has(node.key)"
          :title="appearance.railCollapsed ? node.label : undefined"
          @click="emit('toggle', node.key)"
        >
          <Icon class="nav-ico" :name="node.icon" :size="18" />
          <span class="nav-label">{{ node.label }}</span>
          <Icon class="nav-caret" name="chevronRight" :size="14" />
        </button>
        <NavTree
          v-if="opened.has(node.key)"
          :nodes="node.children"
          :active-key="activeKey"
          :opened="opened"
          :depth="depth + 1"
          @go="emit('go', $event)"
          @toggle="emit('toggle', $event)"
        />
      </template>
      <button
        v-else
        type="button"
        :class="['nav-item', node.key === activeKey && 'is-active']"
        :aria-current="node.key === activeKey ? 'page' : undefined"
        :title="appearance.railCollapsed ? node.label : undefined"
        @click="emit('go', node.path)"
      >
        <Icon class="nav-ico" :name="node.icon" :size="18" />
        <span class="nav-label">{{ node.label }}</span>
      </button>
    </template>
  </div>
</template>
