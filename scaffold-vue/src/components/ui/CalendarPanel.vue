<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import IconButton from './IconButton.vue'
import { addDays, addMonths, monthGrid, today, weekdayOf } from '@/utils/date'

/* 月历：DatePicker 与 DateRangePicker 共用。方向键移动日期，PageUp / PageDown 翻月，回车选定。 */
const props = defineProps<{
  start?: string
  end?: string
  min?: string
  max?: string
  /** 已选起点、正在选终点：指针或焦点所在日期作为临时终点预览 */
  picking?: boolean
}>()
const emit = defineEmits<{ (e: 'pick', date: string): void }>()

const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
const now = today()
const grid = ref<HTMLElement | null>(null)
/** 键盘焦点所在日期，同时决定显示哪个月 */
const focused = ref(props.end || props.start || now)
const hovered = ref('')

const month = computed(() => focused.value.slice(0, 7))
const title = computed(() => `${Number(month.value.slice(0, 4))} 年 ${Number(month.value.slice(5))} 月`)
const days = computed(() => monthGrid(focused.value))
const range = computed(() => {
  const ends = [props.start ?? '', props.picking ? (hovered.value || props.start || '') : (props.end ?? '')]
  return ends.sort()
})

const isBlocked = (day: string) => Boolean((props.min && day < props.min) || (props.max && day > props.max))
const label = (day: string) => `${Number(day.slice(0, 4))}年${Number(day.slice(5, 7))}月${Number(day.slice(8))}日`

function dayClass(day: string) {
  const [from, to] = range.value
  const edge = Boolean(from) && (day === from || day === to)
  return ['cal-day', {
    'is-out': day.slice(0, 7) !== month.value,
    'is-today': day === now,
    'is-edge': edge,
    'is-between': Boolean(from) && day > from && day < to,
  }]
}

function focus() {
  nextTick(() => grid.value?.querySelector<HTMLElement>(`[data-day="${focused.value}"]`)?.focus({ preventScroll: true }))
}

function moveTo(day: string) {
  focused.value = day
  hovered.value = day
  focus()
}

function onKey(event: KeyboardEvent) {
  const day = focused.value
  const target: Record<string, () => string> = {
    ArrowLeft: () => addDays(day, -1),
    ArrowRight: () => addDays(day, 1),
    ArrowUp: () => addDays(day, -7),
    ArrowDown: () => addDays(day, 7),
    PageUp: () => addMonths(day, -1),
    PageDown: () => addMonths(day, 1),
    Home: () => addDays(day, -weekdayOf(day)),
    End: () => addDays(day, 6 - weekdayOf(day)),
  }
  if (!target[event.key]) return
  event.preventDefault()
  moveTo(target[event.key]())
}

function pick(day: string) {
  if (isBlocked(day)) return
  focused.value = day
  hovered.value = day
  emit('pick', day)
}

defineExpose({ focus })
</script>

<template>
  <div class="cal">
    <div class="cal-head">
      <IconButton name="chevronsLeft" label="上一年" small @click="focused = addMonths(focused, -12)" />
      <IconButton name="chevronLeft" label="上个月" small @click="focused = addMonths(focused, -1)" />
      <span class="cal-title tnum" aria-live="polite">{{ title }}</span>
      <IconButton name="chevronRight" label="下个月" small @click="focused = addMonths(focused, 1)" />
      <IconButton name="chevronsRight" label="下一年" small @click="focused = addMonths(focused, 12)" />
    </div>
    <div class="cal-grid cal-week" aria-hidden="true"><span v-for="w in WEEKDAYS" :key="w">{{ w }}</span></div>
    <div ref="grid" class="cal-grid" role="group" :aria-label="title" @keydown="onKey" @pointerleave="hovered = ''">
      <button
        v-for="day in days"
        :key="day"
        type="button"
        :class="dayClass(day)"
        :data-day="day"
        :tabindex="day === focused ? 0 : -1"
        :aria-label="label(day)"
        :aria-pressed="day === start || day === end"
        :aria-current="day === now ? 'date' : undefined"
        :disabled="isBlocked(day)"
        @pointerenter="hovered = day"
        @click="pick(day)"
      >{{ Number(day.slice(8)) }}</button>
    </div>
  </div>
</template>
