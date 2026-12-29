<template>
  <div class="ai-chat">
    <!-- 悬浮按钮：可拖动，释放后贴边吸附，位置记忆 -->
    <button
      class="chat-fab"
      :class="{ 'is-open': visible, 'is-dragging': dragging }"
      :style="fabStyle"
      @pointerdown="onPointerDown"
      @pointermove="onPointerMove"
      @pointerup="onPointerUp"
      @pointercancel="onPointerUp"
      @click="onClick"
      aria-label="茶小智"
    >
      <span class="chat-fab__inner">
        <el-icon v-if="visible" :size="22"><Close /></el-icon>
        <span v-else class="chat-fab__glyph">智</span>
      </span>
    </button>

    <!-- 聊天窗口：transform-origin 跟随贴边侧，弹出方向与窗口位置一致 -->
    <transition name="chat-pop">
      <div
        v-if="visible"
        class="chat-window"
        :class="`chat-window--${fabSide}`"
        :style="{ transformOrigin: fabSide === 'left' ? 'bottom left' : 'bottom right' }"
      >
        <div class="chat-head">
          <div class="chat-head__seal seal seal--sm">茶</div>
          <div class="chat-head__meta">
            <div class="chat-head__name">茶小智</div>
            <div class="chat-head__sub">为你寻一盏好茶</div>
          </div>
          <button class="chat-close" @click="visible = false" aria-label="关闭">
            <el-icon :size="16"><Close /></el-icon>
          </button>
        </div>

        <div class="chat-body" ref="bodyRef">
          <div v-for="(msg, i) in messages" :key="i" :class="['msg', `msg--${msg.role}`]">
            <div class="msg__bubble">{{ msg.content }}</div>
          </div>
          <!-- 仅在等待 AI 首字时显示；首个 token 到达后由流式气泡接管 -->
          <div v-if="thinking" class="msg msg--ai">
            <div class="msg__bubble msg__bubble--muted">烹茶中…</div>
          </div>
        </div>

        <div class="chat-input">
          <el-input
            v-model="input"
            placeholder="说点什么，如「推荐一杯不苦的茶」"
            @keyup.enter="onEnterKey"
            :disabled="loading"
            size="default"
          />
          <el-button type="primary" @click="sendMessage" :loading="loading" :disabled="!input.trim()">
            发送
          </el-button>
        </div>
      </div>
    </transition>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, onBeforeUnmount } from 'vue'
import { Close } from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { handleUnauthorized } from '@/utils/request'

// FAB 尺寸与边界（px）；列宽/边距与 tokens.css --app-col-* 保持一致
const FAB_SIZE = 54
const TOP_MARGIN = 12         // 顶部最小距离
const BOTTOM_MARGIN = 90      // 底部最小距离（避开底部导航栏 + 安全区近似）
const DRAG_THRESHOLD = 6      // 超过此位移才视为拖动，否则当作点击
const STORAGE_KEY = 'teasmart:ai-fab-pos'
const DESKTOP_BREAK = 720     // 与 AppShell / AiChat @media 断点同步

// 缓存 CSS 变量值，避免在高频拖拽事件中反复读取 getComputedStyle
let cachedColWidth = 600
let cachedEdgeMargin = 18

function readLayoutTokens() {
  const style = getComputedStyle(document.documentElement)
  const w = parseFloat(style.getPropertyValue('--app-col-width'))
  const e = parseFloat(style.getPropertyValue('--app-col-edge'))
  cachedColWidth = Number.isFinite(w) ? w : 600
  cachedEdgeMargin = Number.isFinite(e) ? e : 18
}

readLayoutTokens()

const userStore = useUserStore()
const visible = ref(false)
const input = ref('')
const loading = ref(false)
const thinking = ref(false)   // 等待 AI 首字，独立于 loading
const messages = ref([])
const bodyRef = ref()

// FAB 定位（fixed 的 left/top，px）与贴边方向
const fabPos = ref({ x: 0, y: 0 })
const fabSide = ref('right')
const dragging = ref(false)
const dragState = ref(null)   // { startX, startY, originX, originY, pointerId, moved }

let abortCtrl = null          // 当前 SSE 请求的 AbortController，组件卸载时中止
let scrollScheduled = false   // scrollToBottom 的 rAF 合并标记

const fabStyle = computed(() => ({
  left: `${fabPos.value.x}px`,
  top: `${fabPos.value.y}px`,
}))

// 某一侧贴边时的 x 坐标：桌面端对齐居中列，移动端对齐视口边缘
function edgeX(side) {
  const vw = window.innerWidth
  if (vw >= DESKTOP_BREAK) {
    const colLeft = (vw - cachedColWidth) / 2
    return side === 'left'
      ? colLeft + cachedEdgeMargin
      : colLeft + cachedColWidth - FAB_SIZE - cachedEdgeMargin
  }
  return side === 'left' ? cachedEdgeMargin : vw - FAB_SIZE - cachedEdgeMargin
}

function defaultPosition() {
  const vh = window.innerHeight
  return { x: edgeX('right'), y: vh - FAB_SIZE - BOTTOM_MARGIN }
}

function clampPos(x, y) {
  const vw = window.innerWidth
  const vh = window.innerHeight
  return {
    x: Math.min(Math.max(x, cachedEdgeMargin), vw - FAB_SIZE - cachedEdgeMargin),
    y: Math.min(Math.max(y, TOP_MARGIN), vh - FAB_SIZE - BOTTOM_MARGIN),
  }
}

function snapToEdge() {
  const vw = window.innerWidth
  const side = fabPos.value.x + FAB_SIZE / 2 < vw / 2 ? 'left' : 'right'
  fabPos.value = { x: edgeX(side), y: fabPos.value.y }
  fabSide.value = side
}

function loadPos() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return false
    const { side, y } = JSON.parse(raw)
    const resolved = side === 'left' ? 'left' : 'right'
    // 校验 y 为有限数值，避免旧格式/被篡改导致 NaN 定位
    const yNum = Number(y)
    if (!Number.isFinite(yNum)) return false
    fabPos.value = clampPos(edgeX(resolved), yNum)
    fabSide.value = resolved
    return true
  } catch {
    return false
  }
}

function savePos() {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify({ side: fabSide.value, y: fabPos.value.y }))
  } catch {
    /* 忽略隐私模式等写入失败 */
  }
}

// —— 拖动：按下→移动→释放；未越过阈值视为点击，由 @click 处理开关 ——
function onPointerDown(e) {
  if (e.pointerType === 'mouse' && e.button !== 0) return
  dragState.value = {
    startX: e.clientX,
    startY: e.clientY,
    originX: fabPos.value.x,
    originY: fabPos.value.y,
    pointerId: e.pointerId,
    moved: false,
  }
  e.currentTarget.setPointerCapture?.(e.pointerId)
}

function onPointerMove(e) {
  const s = dragState.value
  if (!s || s.pointerId !== e.pointerId) return
  const dx = e.clientX - s.startX
  const dy = e.clientY - s.startY
  if (!s.moved && Math.hypot(dx, dy) > DRAG_THRESHOLD) {
    s.moved = true
    dragging.value = true
  }
  if (s.moved) {
    fabPos.value = clampPos(s.originX + dx, s.originY + dy)
  }
}

let suppressClick = false   // 拖动结束后吞掉紧接着的那次 click

function onPointerUp(e) {
  const s = dragState.value
  if (!s) return
  const wasMoved = s.moved
  try { e.currentTarget.releasePointerCapture?.(s.pointerId) } catch { /* noop */ }
  dragState.value = null
  if (wasMoved) {
    suppressClick = true
    snapToEdge()
    savePos()
    dragging.value = false
    setTimeout(() => { suppressClick = false }, 0)
  }
}

function onClick() {
  if (suppressClick) {
    suppressClick = false   // 拖动已消费，吞掉这次 click
    return
  }
  visible.value = !visible.value
}

function onResize() {
  readLayoutTokens()
  // 视口变化后约束 y 并以当前侧重新贴边 x（单次写入，避免中间态与无用计算）
  const clamped = clampPos(fabPos.value.x, fabPos.value.y)
  fabPos.value = { x: edgeX(fabSide.value), y: clamped.y }
}

// 在 setup 同步初始化位置，首帧即位于正确位，避免从 (0,0) 滑入
if (!loadPos()) {
  fabPos.value = defaultPosition()
  fabSide.value = 'right'
}

onMounted(() => {
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  abortCtrl?.abort()   // 组件卸载（如登出）时中止在途的流式请求
})

// 纵深防御：token 变化（登出或切换账号）时中止在途请求并清空会话状态，避免跨账号串话
watch(
  () => userStore.token,
  () => {
    abortCtrl?.abort()
    abortCtrl = null
    messages.value = []
    input.value = ''
    loading.value = false
    thinking.value = false
    visible.value = false
  }
)

async function sendMessage() {
  const text = input.value.trim()
  if (!text || loading.value) return

  // 历史多轮上下文：已有消息转为 user/assistant；排除占位/错误气泡，避免污染上下文。
  // 截断统一由后端 MAX_HISTORY 负责（单一来源），前端发全量历史。
  const history = messages.value
    .filter((m) => m.content && m.content.trim() && !m.placeholder)
    .map((m) => ({
      role: m.role === 'ai' ? 'assistant' : 'user',
      content: m.content,
    }))

  messages.value.push({ role: 'user', content: text })
  input.value = ''
  loading.value = true
  thinking.value = true
  scrollToBottom()

  abortCtrl = new AbortController()
  let aiContent = ''
  let aiMsgIndex = -1
  let renderedAiContent = ''
  let renderFrame = 0

  const applyAiContent = () => {
    renderFrame = 0
    if (aiMsgIndex < 0 || renderedAiContent === aiContent) return
    messages.value[aiMsgIndex].content = aiContent
    renderedAiContent = aiContent
    scrollToBottom()
  }

  const scheduleAiRender = () => {
    if (renderFrame) return
    renderFrame = requestAnimationFrame(applyAiContent)
  }

  const flushAiRender = () => {
    if (renderFrame) {
      cancelAnimationFrame(renderFrame)
      renderFrame = 0
    }
    applyAiContent()
  }

  try {
    const response = await fetch(`${import.meta.env.BASE_URL}api/ai/chat`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Authorization': `Bearer ${userStore.token}`,
      },
      body: JSON.stringify({ message: text, history }),
      signal: abortCtrl.signal,
    })

    // 鉴权失败：401 走与 axios 拦截器一致的登出+跳登录后直接返回（finally 复位状态），
    // 不再 throw 进 catch 推"小智暂歇"，避免登出过程中冒出占位气泡。
    if (!response.ok) {
      if (response.status === 401) {
        handleUnauthorized()
        return
      }
      throw new Error(`AI 服务返回 ${response.status}`)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''            // 跨 chunk 的不完整行
    let currentEvent = 'message'
    let errorDisplayed = false
    const pendingData = []     // 当前 SSE 事件内累积的 data: 行（事件由空行结束，多行用 \n 拼接）

    const flushEvent = () => {
      const eventName = currentEvent
      currentEvent = 'message'
      if (pendingData.length === 0) return
      const data = pendingData.join('\n')
      pendingData.length = 0
      if (!data || data === '[DONE]') return
      if (eventName === 'error') {
        flushAiRender()
        thinking.value = false
        messages.value.push({ role: 'ai', content: data, placeholder: true })
        errorDisplayed = true
        scrollToBottom()
        return
      }
      // 首个 token 到达：插入 AI 气泡，并停止「烹茶中…」
      if (aiMsgIndex < 0) {
        aiMsgIndex = messages.value.length
        messages.value.push({ role: 'ai', content: '' })
        thinking.value = false
      }
      aiContent += data
      scheduleAiRender()
    }

    const processLine = (rawLine) => {
      const line = rawLine.replace(/\r$/, '')
      if (line === '') { flushEvent(); return }       // 空行 = 事件结束
      if (line.startsWith('event:')) {
        let val = line.slice(6)
        if (val.startsWith(' ')) val = val.slice(1)
        currentEvent = val || 'message'
        return
      }
      if (line.startsWith('data:')) {
        // SSE 约定：字段值为冒号后的内容，仅去掉一个前导空格（保留其余空白，避免丢词间空格/换行）
        let val = line.slice(5)
        if (val.startsWith(' ')) val = val.slice(1)
        pendingData.push(val)
      }
      // 其它行（id:/retry:/注释）忽略
    }

    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop()   // 末段可能不完整（无换行结尾），留到下次拼接
      for (const line of lines) processLine(line)
    }
    buffer += decoder.decode()                // 冲刷 UTF-8 解码器尾部残留字节
    if (buffer !== '') {
      for (const line of buffer.split('\n')) processLine(line)
    }
    flushEvent()                              // flush 未以空行收尾的最后一个事件
    flushAiRender()                           // 确保结束前渲染最后一批已合并 token

    // 如果没有收到任何内容且未展示后端错误，显示提示（标记占位，不计入下一轮上下文）
    if (!aiContent && !errorDisplayed) {
      messages.value.push({ role: 'ai', content: '小智暂歇，稍后再来', placeholder: true })
    }
  } catch (e) {
    if (e?.name === 'AbortError') return   // 主动中止（卸载），不计为错误
    flushAiRender()
    // 只有当前消息为空时才显示错误（标记占位）
    const lastMsg = messages.value[messages.value.length - 1]
    if (!lastMsg || lastMsg.role !== 'ai' || !lastMsg.content) {
      messages.value.push({ role: 'ai', content: '小智暂歇，稍后再来', placeholder: true })
    }
  } finally {
    flushAiRender()
    loading.value = false
    thinking.value = false
    abortCtrl = null
    scrollToBottom()
  }
}

function onEnterKey(e) {
  // 输入法组合中（如拼音选词的 Enter）不触发发送
  if (e && e.isComposing) return
  sendMessage()
}

// 流式期间每 token 都会调用，用 rAF 合并到同一帧，避免每 token 一次重排
function scrollToBottom() {
  if (scrollScheduled) return
  scrollScheduled = true
  requestAnimationFrame(() => {
    scrollScheduled = false
    if (bodyRef.value) bodyRef.value.scrollTop = bodyRef.value.scrollHeight
  })
}
</script>

<style scoped>
/* 悬浮按钮：墨绿圆 + 金线环 + 印章字；left/top 由 JS 内联控制 */
.chat-fab {
  position: fixed;
  width: 54px;
  height: 54px;
  border-radius: 50%;
  border: none;
  padding: 0;
  cursor: pointer;
  background: var(--tea-ink);
  box-shadow: 0 8px 24px rgba(24, 40, 25, 0.35);
  z-index: 1000;
  transition: transform 0.25s, box-shadow 0.25s, left 0.2s ease, top 0.2s ease;
  touch-action: none;          /* 拖动时阻止页面滚动 */
  user-select: none;
  -webkit-user-select: none;
}
.chat-fab:hover {
  transform: translateY(-2px);
  box-shadow: 0 12px 28px rgba(24, 40, 25, 0.42);
}
.chat-fab.is-dragging {
  transition: none;            /* 跟手无延迟 */
  transform: scale(1.06);
  cursor: grabbing;
  box-shadow: 0 14px 32px rgba(24, 40, 25, 0.48);
}
.chat-fab__inner {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  border-radius: 50%;
  box-shadow: inset 0 0 0 1.5px var(--tea-gold);
  color: #f7e9c6;
}
.chat-fab__glyph {
  font-family: var(--font-heading);
  font-weight: 700;
  font-size: 22px;
  line-height: 1;
}

/* 窗口：水平方向跟随 FAB 贴边侧 */
.chat-window {
  position: fixed;
  bottom: calc(150px + env(safe-area-inset-bottom));
  width: min(340px, calc(100vw - 36px));
  height: min(460px, 60vh);
  background: var(--tea-paper-2);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-float);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  z-index: 1000;
  border: 1px solid var(--tea-line);
}
.chat-window--right {
  right: 18px;
}
.chat-window--left {
  left: 18px;
}
.chat-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  background: var(--tea-ink);
  color: #f5efe0;
  position: relative;
}
.chat-head::after {
  content: '';
  position: absolute;
  left: 14px;
  right: 14px;
  bottom: 0;
  height: 1px;
  background: linear-gradient(90deg, transparent, var(--tea-gold), transparent);
  opacity: 0.8;
}
.chat-head .seal {
  transform: rotate(0);
  background: #f7e9c6;
  color: var(--tea-vermilion);
  box-shadow: inset 0 0 0 1.5px var(--tea-vermilion);
}
.chat-head__name {
  font-family: var(--font-heading);
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 1px;
}
.chat-head__sub {
  font-size: 11px;
  opacity: 0.7;
  margin-top: 1px;
}
.chat-close {
  margin-left: auto;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  border: none;
  padding: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.12);
  color: #f5efe0;
  cursor: pointer;
  transition: background 0.2s;
}
.chat-close:hover {
  background: rgba(255, 255, 255, 0.24);
}

.chat-body {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  background:
    radial-gradient(circle at 20% 12%, rgba(184, 149, 106, 0.06) 0, transparent 50%),
    var(--tea-paper);
}
.msg {
  margin-bottom: 10px;
  display: flex;
}
.msg--user {
  justify-content: flex-end;
}
.msg--ai {
  justify-content: flex-start;
}
.msg__bubble {
  max-width: 82%;
  padding: 9px 13px;
  border-radius: 14px;
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
  white-space: pre-wrap;
}
.msg--user .msg__bubble {
  background: var(--tea-ink);
  color: #f5efe0;
  border-bottom-right-radius: 4px;
}
.msg--ai .msg__bubble {
  background: var(--tea-paper-2);
  color: var(--tea-ink-text);
  border: 1px solid var(--tea-line);
  border-bottom-left-radius: 4px;
}
.msg__bubble--muted {
  color: var(--tea-text-3);
  font-style: italic;
}

.chat-input {
  display: flex;
  gap: 8px;
  padding: 10px;
  border-top: 1px solid var(--tea-line);
  background: var(--tea-paper-2);
}

/* 弹出动画 */
.chat-pop-enter-active,
.chat-pop-leave-active {
  transition: transform 0.25s cubic-bezier(0.22, 0.61, 0.36, 1), opacity 0.25s;
  transform-origin: bottom right;
}
.chat-pop-enter-from,
.chat-pop-leave-to {
  transform: scale(0.9) translateY(10px);
  opacity: 0;
}

/* 桌面端：FAB 与窗口对齐居中列两侧（列宽/边距见 tokens.css --app-col-*） */
@media (min-width: 720px) {
  .chat-window--right {
    right: calc(50% - var(--app-col-width) / 2 + var(--app-col-edge));
    left: auto;
  }
  .chat-window--left {
    left: calc(50% - var(--app-col-width) / 2 + var(--app-col-edge));
    right: auto;
  }
}
</style>
