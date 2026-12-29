import { defineStore } from 'pinia'
import { ref } from 'vue'
import { reset as resetCartCount } from '@/composables/useCartCount'

function loadStoredUserInfo() {
  const raw = localStorage.getItem('userInfo')
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed
    }
  } catch {
    // ignore corrupted JSON
  }
  localStorage.removeItem('userInfo')
  return null
}

export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem('token') || '')
  const userInfo = ref(loadStoredUserInfo())

  function setLogin(data) {
    resetCartCount()
    token.value = data.token
    userInfo.value = data.user
    localStorage.setItem('token', data.token)
    localStorage.setItem('userInfo', JSON.stringify(data.user))
  }

  function setUserInfo(info) {
    userInfo.value = info
    localStorage.setItem('userInfo', JSON.stringify(info))
  }

  function logout() {
    token.value = ''
    userInfo.value = null
    localStorage.removeItem('token')
    localStorage.removeItem('userInfo')
    resetCartCount()
  }

  const isAdmin = () => userInfo.value?.role === 'ADMIN'

  return { token, userInfo, setLogin, setUserInfo, logout, isAdmin }
})
