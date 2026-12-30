<template>
  <div class="auth ink-texture">
    <div class="auth__card rise">
      <div class="auth__brand">
        <div class="seal seal--lg auth__seal">茶</div>
        <div class="auth__wordmark font-display">TeaSmart</div>
        <div class="auth__cn font-heading">茶小智</div>
      </div>
      <p class="auth__poem">欢迎加入茶小智，品味现制好茶</p>

      <hr class="gold-line auth__divider" />

      <el-form ref="formRef" :model="form" :rules="rules" @submit.prevent="handleRegister" size="large" class="auth__form">
        <el-form-item prop="username">
          <el-input v-model="form.username" placeholder="请输入用户名" :prefix-icon="User" />
        </el-form-item>
        <el-form-item prop="password">
          <el-input v-model="form.password" type="password" placeholder="请输入密码（至少 6 位）" :prefix-icon="Lock" show-password />
        </el-form-item>
        <el-form-item prop="phone">
          <el-input v-model="form.phone" maxlength="20" placeholder="请输入手机号（选填）" :prefix-icon="Phone" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit" class="auth__btn" :loading="loading">注册</el-button>
        </el-form-item>
      </el-form>

      <div class="auth__links">
        <router-link to="/login">已有账号？立即登录</router-link>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { register } from '@/api'
import { ElMessage } from 'element-plus'
import { User, Lock, Phone } from '@element-plus/icons-vue'

const router = useRouter()
const formRef = ref()
const loading = ref(false)

const form = reactive({ username: '', password: '', phone: '' })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' },
             { min: 2, max: 50, message: '用户名长度为 2-50 个字符', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' },
             { min: 6, max: 100, message: '密码长度为 6-100 位', trigger: 'blur' }],
}

async function handleRegister() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    await register(form)
    ElMessage.success('注册成功，请登录')
    router.push('/login')
  } catch (e) {
    ElMessage.error(e.message || '注册失败')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.auth {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px 16px;
}
.auth__card {
  width: 100%;
  max-width: 380px;
  background: var(--tea-paper-2);
  border: 1px solid var(--tea-line);
  border-radius: var(--radius-lg);
  padding: 36px 30px 28px;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.4);
  text-align: center;
  position: relative;
}
.auth__card::before {
  content: '';
  position: absolute;
  inset: 6px;
  border: 1px solid var(--tea-line);
  border-radius: calc(var(--radius-lg) - 4px);
  pointer-events: none;
  opacity: 0.6;
}
.auth__brand {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}
.auth__seal {
  transform: rotate(-6deg);
  margin-bottom: 4px;
}
.auth__wordmark {
  font-size: 38px;
  font-weight: 600;
  color: var(--tea-ink);
  letter-spacing: 2px;
  line-height: 1;
}
.auth__cn {
  font-size: 15px;
  color: var(--tea-amber);
  letter-spacing: 8px;
  padding-left: 8px;
}
.auth__poem {
  margin: 14px 0 0;
  font-family: var(--font-heading);
  font-size: 13px;
  color: var(--tea-text-3);
  letter-spacing: 3px;
}
.auth__divider {
  margin: 22px 0 24px;
}
.auth__btn {
  width: 100%;
  height: 46px;
  border-radius: var(--radius);
  font-family: var(--font-heading);
  font-size: 16px;
  letter-spacing: 6px;
  text-indent: 6px;
}
.auth__links {
  margin-top: 18px;
  font-size: 13px;
}
.auth__links a {
  color: var(--tea-ink);
  border-bottom: 1px solid var(--tea-gold);
  padding-bottom: 1px;
}
</style>
