<script setup lang="ts">
import { ref } from 'vue'
import Icon from '@/components/Icon.vue'
import { overlayEnter, overlayLeave } from '@/composables/motion'
import { floatingLayerFor } from '@/composables/focus'
import { useFloating } from '@/composables/floating'

/* 日期控件的外壳：触发按钮 + 浮层。只供 DatePicker 与 DateRangePicker 使用。 */
const props = defineProps<{
  text: string
  placeholder: string
  /** 浮层的朗读名称 */
  label: string
  clearable?: boolean
  disabled?: boolean
  invalid?: boolean
}>()
const emit = defineEmits<{ (e: 'clear'): void; (e: 'opened'): void }>()

const trigger = ref<HTMLElement | null>(null)
const panel = ref<HTMLElement | null>(null)
const { open, pos, show, hide } = useFloating(trigger, panel, { minWidth: 276, height: 340, autoWidth: true })

async function openPanel() {
  if (props.disabled) return
  await show()
  emit('opened')
}

function onTriggerKey(event: KeyboardEvent) {
  if (open.value || !['ArrowDown', 'ArrowUp'].includes(event.key)) return
  event.preventDefault()
  openPanel()
}

/** Esc 只关日历不关外层弹窗；Tab 在日历内循环 */
function onPanelKey(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    hide(true)
  } else if (event.key === 'Tab' && panel.value) {
    event.stopPropagation()
    const items = Array.from(panel.value.querySelectorAll<HTMLElement>('button:not([disabled]):not([tabindex="-1"])'))
    const edge = event.shiftKey ? items[0] : items[items.length - 1]
    if (document.activeElement !== edge) return
    event.preventDefault()
    ;(event.shiftKey ? items[items.length - 1] : items[0])?.focus()
  }
}

defineExpose({ close: () => hide(true) })
</script>

<template>
  <button
    ref="trigger"
    type="button"
    :class="['input-shell', 'select-trigger', invalid && 'is-invalid', disabled && 'is-disabled']"
    :disabled="disabled"
    aria-haspopup="dialog"
    :aria-expanded="open"
    @click="open ? hide() : openPanel()"
    @keydown="onTriggerKey"
  >
    <span :class="['select-value tnum', !text && 'is-placeholder']">{{ text || placeholder }}</span>
    <span v-if="clearable && text && !disabled" class="input-clear" role="button" aria-label="清空" @click.stop="emit('clear')"><Icon name="x" :size="14" /></span>
    <Icon v-else class="select-caret" name="calendar" :size="15" />
  </button>
  <Teleport to="body">
    <Transition :css="false" @enter="(el, done) => overlayEnter(el, done, 'pop')" @leave="(el, done) => overlayLeave(el, done, 'pop')">
      <div
        v-if="open"
        ref="panel"
        class="date-panel m-float"
        role="dialog"
        :aria-label="label"
        :style="{ top: `${pos.top}px`, left: `${pos.left}px`, zIndex: floatingLayerFor(trigger) }"
        @keydown="onPanelKey"
      >
        <slot />
      </div>
    </Transition>
  </Teleport>
</template>
