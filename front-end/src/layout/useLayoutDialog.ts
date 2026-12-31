import { onBeforeUnmount, ref } from 'vue'

// 设置页可继续打开账户弹窗，仅最后一层关闭时恢复原有滚动条和内边距。
const openDialogs = new Set<HTMLDialogElement>()
let previousOverflow = ''
let previousPadding = ''

function lockScroll(dialog: HTMLDialogElement) {
  openDialogs.add(dialog)
  if (openDialogs.size > 1) return

  const { body, documentElement } = document
  previousOverflow = body.style.overflow
  previousPadding = body.style.paddingRight
  const scrollbarWidth = window.innerWidth - documentElement.clientWidth
  if (scrollbarWidth > 0) {
    const padding = Number.parseFloat(getComputedStyle(body).paddingRight) || 0
    body.style.paddingRight = `${padding + scrollbarWidth}px`
  }
  body.style.overflow = 'hidden'
}

function unlockScroll(dialog: HTMLDialogElement) {
  if (!openDialogs.delete(dialog) || openDialogs.size) return
  document.body.style.overflow = previousOverflow
  document.body.style.paddingRight = previousPadding
}

function animateDialog(dialog: HTMLDialogElement, closing: boolean) {
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const mobile = window.matchMedia('(max-width: 760px)').matches
  if (closing) {
    return dialog.animate(
      mobile
        ? [{ transform: 'translateY(0)' }, { transform: 'translateY(105%)' }]
        : [
            { transform: 'translateY(0) scale(1)', opacity: 1 },
            { transform: 'translateY(12px) scale(0.97)', opacity: 0 },
          ],
      { duration: 260, easing: 'cubic-bezier(0.4, 0, 0.8, 0.4)', fill: 'forwards' },
    )
  }
  return dialog.animate(
    mobile
      ? [
          { transform: 'translateY(105%)', opacity: 1 },
          { transform: 'translateY(0)', opacity: 1 },
        ]
      : [
          { transform: 'translateY(20px) scale(0.94)', opacity: 0 },
          { transform: 'translateY(0) scale(1)', opacity: 1 },
        ],
    { duration: 520, easing: 'cubic-bezier(0.22, 1.08, 0.36, 1)' },
  )
}

export function useLayoutDialog(afterClose: () => void) {
  const dialog = ref<HTMLDialogElement | null>(null)
  const closing = ref(false)
  let animation: Animation | undefined

  function open() {
    const element = dialog.value
    if (!element || element.open || closing.value) return
    element.showModal()
    lockScroll(element)
    animation = animateDialog(element, false)
  }

  async function close() {
    const element = dialog.value
    if (!element?.open || closing.value) return
    closing.value = true
    animation?.cancel()
    animation = animateDialog(element, true)
    if (animation) await animation.finished.catch(() => undefined)
    if (closing.value && element.open) element.close()
  }

  function closeOnBackdrop(event: MouseEvent) {
    const element = dialog.value
    if (!element || event.target !== element) return
    const { left, right, top, bottom } = element.getBoundingClientRect()
    if (
      event.clientX < left ||
      event.clientX > right ||
      event.clientY < top ||
      event.clientY > bottom
    ) {
      void close()
    }
  }

  function cleanup() {
    animation?.cancel()
    animation = undefined
    closing.value = false
    if (dialog.value) unlockScroll(dialog.value)
  }

  function onClosed() {
    cleanup()
    afterClose()
  }

  onBeforeUnmount(cleanup)
  return { dialog, closing, open, close, closeOnBackdrop, onClosed }
}
