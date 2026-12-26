<script setup lang="ts">
import { computed } from 'vue'
import { sparkPath } from '../utils/format'

/* 实时走势：固定时间窗，新读数从右侧进入。两条序列共用纵轴（如下载 / 上传）。 */
const props = withDefaults(defineProps<{
  label: string
  value: string
  values: number[]
  secondary?: number[]
  /** 纵轴上限；不传时按当前峰值自动取 */
  max?: number
  tone?: 'blue' | 'lime'
}>(), {
  tone: 'blue',
})

const top = computed(() => props.max ?? Math.max(1024, ...props.values, ...(props.secondary ?? [])) * 1.15)
const main = computed(() => sparkPath(props.values, top.value))
const extra = computed(() => (props.secondary ? sparkPath(props.secondary, top.value).line : ''))
</script>

<template>
  <div :class="['trace', `tone-${tone}`]">
    <div class="trace-head">
      <span class="trace-label">{{ label }}</span>
      <span class="trace-value tnum">{{ value }}</span>
    </div>
    <svg class="trace-plot" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
      <path class="trace-area" :d="main.area" />
      <path v-if="extra" class="trace-line is-extra" :d="extra" />
      <path class="trace-line" :d="main.line" />
    </svg>
  </div>
</template>
