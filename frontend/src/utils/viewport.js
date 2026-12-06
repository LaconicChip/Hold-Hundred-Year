// 版式断点：手机竖屏（窄屏）与 PC/平板横屏（宽屏）的分界。
//
// 交易面板两端版式差异太大（宽屏是纵版下单台，窄屏是东方财富那种左右两栏抽屉），
// 单靠 CSS 媒体查询切会互相打架，所以组件按这个标志选 DOM 分支，样式各写各的。
//
// 注意：StockDetail.vue 里 `.detail-side` 变底部抽屉用的是同一个数（1100px 的
// @media）。CSS 读不到这里，改断点必须两处一起改。
import { ref, onMounted, onUnmounted } from 'vue'

export const NARROW_MAX = 1100

/** 返回一个响应式的 isNarrow：宽度 <= NARROW_MAX 为真，窗口跨断点时自动跟随。 */
export function useIsNarrow() {
  const mq = window.matchMedia(`(max-width: ${NARROW_MAX}px)`)
  const isNarrow = ref(mq.matches)
  const onChange = (e) => { isNarrow.value = e.matches }
  onMounted(() => {
    if (mq.addEventListener) mq.addEventListener('change', onChange)
    else mq.addListener(onChange) // iOS 13 一类老 Safari
  })
  onUnmounted(() => {
    if (mq.removeEventListener) mq.removeEventListener('change', onChange)
    else mq.removeListener(onChange)
  })
  return isNarrow
}
