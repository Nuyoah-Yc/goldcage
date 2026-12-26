<script setup lang="ts">
import { computed, ref } from 'vue'
import CalendarPanel from './CalendarPanel.vue'
import DatePopover from './DatePopover.vue'
import { parseDate, today } from '@/utils/date'

/* 日期选择：值为 YYYY-MM-DD 文本，空字符串表示未选。min / max 为可选范围。 */
const props = withDefaults(defineProps<{
  modelValue?: string | null
  placeholder?: string
  min?: string
  max?: string
  clearable?: boolean
  disabled?: boolean
  invalid?: boolean
}>(), {
  placeholder: '请选择日期',
  clearable: true,
})
const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

const popover = ref<InstanceType<typeof DatePopover> | null>(null)
const calendar = ref<InstanceType<typeof CalendarPanel> | null>(null)
// 后端可能返回带时间的文本，只取日期部分
const value = computed(() => (parseDate(props.modelValue?.slice(0, 10)) ? props.modelValue!.slice(0, 10) : ''))
const now = today()
const todayBlocked = computed(() => Boolean((props.min && now < props.min) || (props.max && now > props.max)))

function pick(day: string) {
  emit('update:modelValue', day)
  popover.value?.close()
}
</script>

<template>
  <DatePopover
    ref="popover"
    label="选择日期"
    :text="value"
    :placeholder="placeholder"
    :clearable="clearable"
    :disabled="disabled"
    :invalid="invalid"
    @clear="emit('update:modelValue', '')"
    @opened="calendar?.focus()"
  >
    <CalendarPanel ref="calendar" :start="value" :end="value" :min="min" :max="max" @pick="pick" />
    <div class="date-presets"><button type="button" class="date-preset" :disabled="todayBlocked" @click="pick(now)">今天</button></div>
  </DatePopover>
</template>
