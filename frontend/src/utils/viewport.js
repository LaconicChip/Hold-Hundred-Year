// 版式断点：手机竖屏（窄屏）与 PC/平板横屏（宽屏）的分界。
//
// 交易面板两端版式差异太大（宽屏是纵版下单台，窄屏是东方财富那种左右两栏抽屉），
// 单靠 CSS 媒体查询切会互相打架，所以组件按这个标志选 DOM 分支，样式各写各的。
//
// 注意：CSS 读不到这里，改这个数必须同时改 StockDetail.vue 里两处 @media——
// 一处是 `.detail-grid` 收成单列（否则 901~1100 会既不走抽屉、又丢掉右侧栏），
// 一处是 `.detail-side` 变抽屉 + `.trade-fab` 显隐。三处不同步就会出现
// "桌面模板塞进手机抽屉"或"手机抽屉挂在桌面侧栏位"。
//
// 定在 900 而不是 1100：iPad 10.9 横屏是 1080、iPad 10.2 横屏是 1024，都属于
// 用户说的"平板横屏要宽屏版式"那一侧；手机横屏（iPhone 15 Pro 852）与 iPad 竖屏
// （820/834）留在窄屏这侧。
//
// StatusBar.vue 里那条 `@media (max-width: 1100px)` 是指数大字自己收尺寸用的，
// 与版式分支无关，故意不跟着降——否则 901~1100 的窗口里大字会顶出状态条。
import { ref, onMounted, onUnmounted } from 'vue'

export const NARROW_MAX = 900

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
