<template>
  <!-- NPC 头像：优先加载 AI 生成 PNG，缺图则按姓氏色块兜底 -->
  <span class="npc-avatar" :class="{ 'is-pop': pop }" :style="avatarStyle">
    <img v-if="imgUrl" :src="imgUrl" :alt="npc" class="npc-img" />
    <span v-else class="npc-ch">{{ fallback.ch }}</span>
  </span>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  // NPC 代码（大小写均可）
  npc: { type: String, required: true },
  size: { type: Number, default: 40 },
  // 新消息头像盖章式弹入；默认关闭，避免整页加载时所有头像一起跳
  pop: { type: Boolean, default: false }
})

// 8 位 NPC 的 PNG 已补齐；未知 code 或未来新增角色仍走字母色块兜底
const modules = import.meta.glob('../assets/img/*.png', { eager: true })

const imgUrl = computed(() => {
  const key = `../assets/img/${props.npc.toLowerCase()}.png`
  const m = modules[key]
  return m ? m.default : null
})

// 已知 NPC 的姓氏与配色（与风格稿头像一致，颜色取令牌不硬编码）
const FALLBACK = {
  DAMA: { ch: '妈', bg: 'var(--av-dama)' },
  LAOWANG: { ch: '王', bg: 'var(--av-lao)' },
  LAOLI: { ch: '李', bg: 'var(--av-li)' },
  CHIEF: { ch: '析', bg: 'var(--av-chief)' },
  JUSHI: { ch: '居', bg: 'var(--av-jushi)' },
  LAOQIAN: { ch: '钱', bg: 'var(--av-laoqian)' },
  XINJIMIN: { ch: '基', bg: 'var(--av-xinjimin)' },
  CHENGXUYUAN: { ch: '猿', bg: 'var(--av-chengxuyuan)' }
}

// 任意未知 code：稳定 hash 配色，首字作为兜底字
const PALETTE = [
  'var(--av-dama)', 'var(--av-lao)', 'var(--av-li)', 'var(--av-chief)', 'var(--av-jushi)',
  'var(--av-laoqian)', 'var(--av-xinjimin)', 'var(--av-chengxuyuan)', 'var(--av-p1)', 'var(--av-p2)'
]
function hashColor(code) {
  let h = 0
  for (const c of code) h = (h * 31 + c.charCodeAt(0)) >>> 0
  return PALETTE[h % PALETTE.length]
}

const fallback = computed(() => {
  const hit = FALLBACK[props.npc.toUpperCase()]
  if (hit) return hit
  return {
    ch: props.npc.charAt(0).toUpperCase(),
    bg: hashColor(props.npc)
  }
})

const avatarStyle = computed(() => ({
  width: props.size + 'px',
  height: props.size + 'px',
  minWidth: props.size + 'px',
  fontSize: Math.round(props.size * 0.42) + 'px',
  background: fallback.value.bg
}))
</script>

<style scoped>
.npc-avatar {
  border: 2px solid var(--ink);
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  transition: transform 0.12s ease-out;
}
.npc-avatar:hover { transform: translateY(-2px); }
.npc-avatar.is-pop { animation: npc-pop 0.3s cubic-bezier(0.2, 0.8, 0.3, 1.2) both; }

@keyframes npc-pop {
  0% { transform: scale(0.72) rotate(-6deg); opacity: 0; }
  70% { transform: scale(1.06) rotate(2deg); opacity: 1; }
  100% { transform: scale(1) rotate(0); opacity: 1; }
}
@media (prefers-reduced-motion: reduce) {
  .npc-avatar,
  .npc-avatar.is-pop { animation: none; transition: none; }
}
.npc-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: 50%;
  display: block;
}
.npc-ch {
  font-family: var(--font-fun);
  color: var(--on-brand);
}
</style>
