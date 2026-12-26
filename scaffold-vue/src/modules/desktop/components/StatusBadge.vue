<script setup lang="ts">
import { computed } from 'vue'
import { Tag } from '@/components/ui'
import type { DesktopStatus } from '../api'
import { STATUS } from '../utils/format'

const props = defineProps<{ status: DesktopStatus }>()
const meta = computed(() => STATUS[props.status] ?? STATUS.unknown)
</script>

<template>
  <Tag :tone="meta.tone" :class="['desk-status', meta.busy && 'is-busy', status === 'running' && 'is-live']" dot>{{ meta.label }}</Tag>
</template>
