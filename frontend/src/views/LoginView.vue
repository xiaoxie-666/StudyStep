<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useAuthStore } from '../stores/auth';
import { ElMessage } from 'element-plus';

const auth = useAuthStore();
const router = useRouter();
const route = useRoute();
const loading = ref(false);
const form = reactive({ username: '', password: '' });

async function submit() {
  if (loading.value) return;

  loading.value = true;
  try {
    await auth.login(form.username.trim(), form.password);

    const fallback = auth.user?.role === 'STUDENT' ? '/courses' : '/dashboard';
    const redirect = route.query.redirect;
    const target = typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//') && !redirect.startsWith('/login')
      ? redirect : fallback;
    await router.replace(target);
    ElMessage.success('登录成功');
  } catch (error) {
    // The shared Axios interceptor already shows the server-side error.
    // Keep the page in place so the user can correct the credentials.
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="login-wrap">
    <div class="login-card">
      <div class="login-mark"><img src="/studystep.svg" alt="" width="40" height="40"><strong>研阶 StudyStep</strong></div>
      <h1>欢迎回来</h1>
      <p class="muted">在线课程与测评</p>
      <el-form label-position="top" @submit.prevent="submit">
        <el-form-item label="用户名">
          <el-input v-model="form.username" size="large" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            size="large"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          style="width:100%"
          :loading="loading"
          @click="submit"
        >
          登录
        </el-button>
      </el-form>
      <p class="muted" style="font-size:12px;margin-top:20px">
        本地演示账号<br>学员 student / Student@123<br>教师 teacher / Teacher@123<br>管理员 admin / Admin@123
      </p>
    </div>
  </div>
</template>
