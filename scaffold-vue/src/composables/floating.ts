import { nextTick, onBeforeUnmount, ref, type Ref } from 'vue'

/* ============================================================
   贴着触发控件弹出的浮层（下拉、日历）：定位、滚动跟随、点外部关闭。
   浮层 Teleport 到 body，避免被弹窗和表格的滚动容器裁切。
   ============================================================ */

export interface FloatingOptions {
  /** 浮层最小宽度；默认不窄于触发控件 */
  minWidth?: number
  /** 首次定位时的估算高度，渲染后按实际尺寸修正 */
  height: number
  /** 宽度由内容决定，不跟随触发控件 */
  autoWidth?: boolean
}

const GAP = 6
const EDGE = 8

export function useFloating(trigger: Ref<HTMLElement | null>, panel: Ref<HTMLElement | null>, options: FloatingOptions) {
  const open = ref(false)
  const pos = ref({ top: 0, left: 0, width: 0 })

  function place() {
    const rect = trigger.value?.getBoundingClientRect()
    if (!rect) return
    const height = panel.value?.offsetHeight ?? options.height
    const minWidth = options.minWidth ?? 0
    const width = options.autoWidth ? (panel.value?.offsetWidth ?? minWidth) : Math.max(rect.width, minWidth)
    const above = rect.top - height - GAP
    const below = rect.bottom + GAP
    let top = below + height + EDGE > window.innerHeight && above >= EDGE ? above : below
    // 上下都放不下时贴住窗口边缘，保证浮层完整可见
    const triggerVisible = rect.bottom > 0 && rect.top < window.innerHeight
    if (triggerVisible) top = Math.max(EDGE, Math.min(top, window.innerHeight - height - EDGE))
    pos.value = { top, left: Math.max(EDGE, Math.min(rect.left, window.innerWidth - width - EDGE)), width }
  }

  function onOutside(event: PointerEvent) {
    const target = event.target as Node
    if (trigger.value?.contains(target) || panel.value?.contains(target)) return
    hide()
  }

  async function show() {
    if (open.value) return
    open.value = true
    place()
    document.addEventListener('pointerdown', onOutside, true)
    window.addEventListener('scroll', place, true)
    window.addEventListener('resize', place)
    await nextTick()
    place()
  }

  function hide(refocus = false) {
    if (!open.value) return
    open.value = false
    document.removeEventListener('pointerdown', onOutside, true)
    window.removeEventListener('scroll', place, true)
    window.removeEventListener('resize', place)
    if (refocus) trigger.value?.focus()
  }

  onBeforeUnmount(() => hide())

  return { open, pos, show, hide }
}
