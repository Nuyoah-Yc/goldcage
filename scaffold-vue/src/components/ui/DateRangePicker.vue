<script setup lang="ts">
import { computed, ref } from 'vue'
import CalendarPanel from './CalendarPanel.vue'
import DatePopover from './DatePopover.vue'
import { rangePresets } from '@/utils/date'

/* 日期范围：v-model:start / v-model:end，均为 YYYY-MM-DD，含首尾两天。点两次选定，先后顺序不限。 */
withDefaults(defineProps<{
  start?: string
  end?: string
  placeholder?: string
  min?: string
  max?: string
  clearable?: boolean
  disabled?: boolean
  invalid?: boolean
}>(), {
  start: '',
  end: '',
  placeholder: '开始日期 ~ 结束日期',
  clearable: true,
})
const emit = defineEmits<{ (e: 'update:start', value: string): void; (e: 'update:end', value: string): void }>()

const popover = ref<InstanceType<typeof DatePopover> | null>(null)
const calendar = ref<InstanceType<typeof CalendarPanel> | null>(null)
/** 已点下的第一个日期，点第二个后才写回 */
const anchor = ref('')
const presets = computed(() => rangePresets())

function apply(start: string, end: string) {
  emit('update:start', start)
  emit('update:end', end)
}

function pick(day: string) {
  if (!anchor.value) {
    anchor.value = day
    return
  }
  const [start, end] = [anchor.value, day].sort()
  apply(start, end)
  popover.value?.close()
}

function choose(start: string, end: string) {
  apply(start, end)
  popover.value?.close()
}

function opened() {
  anchor.value = ''
  calendar.value?.focus()
}
</script>

<template>
  <DatePopover
    ref="popover"
    label="选择日期范围"
    :text="start || end ? `${start || '不限'} ~ ${end || '不限'}` : ''"
    :placeholder="placeholder"
    :clearable="clearable"
    :disabled="disabled"
    :invalid="invalid"
    @clear="apply('', '')"
    @opened="opened"
  >
    <CalendarPanel ref="calendar" :start="anchor || start" :end="anchor || end" :picking="Boolean(anchor)" :min="min" :max="max" @pick="pick" />
    <p class="date-tip" aria-live="polite">{{ anchor ? '再选一个日期作为结束' : '依次点选开始和结束日期' }}</p>
    <div class="date-presets">
      <button v-for="p in presets" :key="p.label" type="button" class="date-preset" @click="choose(p.start, p.end)">{{ p.label }}</button>
    </div>
  </DatePopover>
</template>
