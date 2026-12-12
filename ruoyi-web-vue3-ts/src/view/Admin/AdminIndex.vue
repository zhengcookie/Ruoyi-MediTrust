<template>
  <div class="admin-index">
    <h2 class="page-title">管理台概览</h2>

    <el-alert
      v-if="loadError"
      type="warning"
      :closable="false"
      show-icon
      :title="loadError"
      class="block-gap"
    />

    <el-descriptions :column="2" border title="当前登录管理员">
      <el-descriptions-item label="账号名称">{{ profile.name || '—' }}</el-descriptions-item>
      <el-descriptions-item label="医疗角色">{{ profile.medicalRole || '—' }}</el-descriptions-item>
      <el-descriptions-item label="账号类型">{{ userTypeText }}</el-descriptions-item>
      <el-descriptions-item label="会话凭据">
        {{ hasToken ? '已建立（JWT）' : '未建立' }}
      </el-descriptions-item>
    </el-descriptions>

    <h3 class="section-title">功能模块</h3>
    <el-table :data="modules" border>
      <el-table-column prop="name" label="模块" width="160" />
      <el-table-column prop="ticket" label="实施票" width="110" />
      <el-table-column label="状态" width="120">
        <template #default="scope">
          <el-tag :type="scope.row.pending ? 'info' : 'success'">
            {{ scope.row.pending ? '待实施' : '已可用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="summary" label="说明" />
    </el-table>

    <p class="footnote">
      「待实施」的模块点进去只有实施说明，没有任何示例数据；它们分别由 T5、T7、T8、T9 落地。
    </p>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { getUserDetails } from '@/api/medical'
import { getToken } from '@/utils/auth'

const profile = ref<{ name?: string; medicalRole?: string; userType?: number }>({})
const loadError = ref('')
const hasToken = computed(() => Boolean(getToken()))
const userTypeText = computed(() => {
  const type = profile.value.userType
  if (type === 3) return '管理员（userType=3）'
  if (type === 2) return '医生（userType=2）'
  if (type === 1) return '患者（userType=1）'
  return '—'
})

const modules = [
  { name: '用户与角色', ticket: '本票（#19）', pending: false, summary: '复用 RuoYi 的 /system/user、/system/role 接口' },
  { name: '机构字典', ticket: 'T5', pending: true, summary: '医院与科室字典的维护' },
  { name: '病历元数据', ticket: 'T7', pending: false, summary: '病历版本、内容哈希与上链状态（不含正文）' },
  { name: '审计日志', ticket: 'T8', pending: false, summary: '授权与访问审计记录的检索（已脱敏，可过滤分页）' },
  { name: '运营汇总', ticket: 'T9', pending: false, summary: '存证统计 + 用户/挂号/病历状态分布' },
]

onMounted(async () => {
  try {
    // 用后端自己的 /getInfo 复述身份，而不是只信 localStorage：
    // 这既是「我是谁」的展示，也是守卫结论的旁证。
    const res = await getUserDetails()
    if (res.code === 200) {
      profile.value = { name: res.name, medicalRole: res.medicalRole, userType: res.userType }
    } else {
      loadError.value = res.msg || '读取当前账号信息失败'
    }
  } catch (error) {
    loadError.value = '读取当前账号信息失败：' + String(error)
  }
})
</script>

<style scoped>
.page-title {
  margin: 0 0 16px;
  font-size: 22px;
  font-weight: 600;
  color: #2c3e50;
}

.section-title {
  margin: 28px 0 12px;
  font-size: 16px;
  font-weight: 600;
  color: #2c3e50;
}

.block-gap {
  margin-bottom: 16px;
}

.footnote {
  margin-top: 14px;
  font-size: 13px;
  color: #606266;
}
</style>
