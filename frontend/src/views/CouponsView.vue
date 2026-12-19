<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { learning, type Coupon } from '../api/learning';

const coupons = ref<Coupon[]>([]);
const loading = ref(true);
const error = ref(false);
const redeeming = ref<number>();
const router = useRouter();
const labels = { UNUSED: '待核销', REDEEMED: '已核销', EXPIRED: '已过期' };
async function load() {
  loading.value = true;
  error.value = false;
  try { coupons.value = await learning.coupons(); }
  catch { error.value = true; }
  finally { loading.value = false; }
}
async function redeem(coupon: Coupon) {
  redeeming.value = coupon.id;
  try {
    const access = await learning.redeem(coupon.id);
    await router.push(`/courses/${access.courseId}`);
  } finally {
    redeeming.value = undefined;
  }
}
onMounted(load);
</script>
<template>
  <div class="page learning-page">
    <header class="learning-heading"><h1>我的课券</h1><p>核销课券后即可学习对应课程。</p></header>
    <div class="content-card" v-loading="loading">
      <el-result v-if="error" icon="warning" title="课券加载失败">
        <template #extra><el-button @click="load">重试</el-button></template>
      </el-result>
      <el-empty v-else-if="!loading && !coupons.length" description="暂无课券">
        <RouterLink to="/courses">前往课程广场</RouterLink>
      </el-empty>
      <div v-for="coupon in coupons" :key="coupon.id" class="listing-row">
        <div><strong>{{ coupon.courseTitle }}</strong><p>核销截止 {{ coupon.expiresAt.replace('T', ' ').slice(0, 16) }}（北京时间）</p></div>
        <div class="action-group"><el-tag :type="coupon.status === 'UNUSED' ? 'success' : 'info'">{{ labels[coupon.status] }}</el-tag>
          <el-button v-if="coupon.status === 'UNUSED'" type="primary" :loading="redeeming === coupon.id"
                     :disabled="redeeming !== undefined" @click="redeem(coupon)">核销并学习</el-button>
          <RouterLink v-if="coupon.status === 'REDEEMED'" :to="`/courses/${coupon.courseId}`" class="text-action">进入课程</RouterLink>
        </div>
      </div>
    </div>
  </div>
</template>
