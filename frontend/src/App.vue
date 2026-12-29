<template>
  <router-view />
  <AiChat v-if="showAiChat" :key="chatSessionKey" />
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AiChat from '@/components/AiChat.vue'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const userStore = useUserStore()

const showAiChat = computed(() => Boolean(userStore.token) && !route.path.startsWith('/admin'))
const chatSessionKey = computed(() => userStore.userInfo?.id ?? userStore.token)
</script>
