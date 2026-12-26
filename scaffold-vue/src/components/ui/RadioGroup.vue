<script setup lang="ts" generic="T extends string | number">
import { computed, nextTick, ref } from 'vue'
import Icon from '@/components/Icon.vue'

/* 单选组。选项带 desc 时逐条成卡片，否则横向排开。
   两三个短选项、需要一眼看到当前状态时用 Segmented；选项多时用 Select。 */
export interface RadioOption<V> { label: string; value: V; desc?: string; disabled?: boolean }

const props = defineProps<{
  modelValue?: T | null
  options: Array<RadioOption<T>>
  /** 朗读名称；放在 Field（group）里时可省略 */
  label?: string
  disabled?: boolean
}>()
const emit = defineEmits<{ (e: 'update:modelValue', value: T): void }>()

const root = ref<HTMLElement | null>(null)
const cards = computed(() => props.options.some(o => o.desc))
const enabled = computed(() => props.options.filter(o => !props.disabled && !o.disabled))
/** Tab 只停在选中项；都没选时停在第一个可选项 */
const tabStop = computed(() => (enabled.value.some(o => o.value === props.modelValue) ? props.modelValue : enabled.value[0]?.value))

function onKey(event: KeyboardEvent) {
  const step = ['ArrowRight', 'ArrowDown'].includes(event.key) ? 1 : ['ArrowLeft', 'ArrowUp'].includes(event.key) ? -1 : 0
  if (!step || !enabled.value.length) return
  event.preventDefault()
  const index = enabled.value.findIndex(o => o.value === tabStop.value)
  const next = enabled.value[(index + step + enabled.value.length) % enabled.value.length]
  emit('update:modelValue', next.value)
  nextTick(() => root.value?.querySelector<HTMLElement>('[tabindex="0"]')?.focus())
}
</script>

<template>
  <div ref="root" :class="['radio-group', cards && 'is-cards']" role="radiogroup" :aria-label="label" @keydown="onKey">
    <button
      v-for="o in options"
      :key="String(o.value)"
      type="button"
      role="radio"
      :aria-checked="o.value === modelValue"
      :tabindex="o.value === tabStop ? 0 : -1"
      :disabled="disabled || o.disabled"
      :class="['radio-option', o.value === modelValue && 'is-on', cards && o.value === modelValue && 'm-pill']"
      @click="emit('update:modelValue', o.value)"
    >
      <span class="radio-dot" aria-hidden="true"><Icon v-if="o.value === modelValue" name="check" :size="12" :stroke="2.6" /></span>
      <span>
        <span class="radio-name">{{ o.label }}</span>
        <span v-if="o.desc" class="radio-desc">{{ o.desc }}</span>
      </span>
    </button>
  </div>
</template>
