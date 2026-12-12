<template>
  <div class="admin-users">
    <h2 class="page-title">用户与角色管理</h2>
    <p class="subtitle">
      数据来自既有后端接口 <code>/system/user/list</code> 与 <code>/system/role/list</code>（RuoYi 自带，未新增任何接口）。
    </p>

    <el-alert
      v-if="userError"
      type="warning"
      :closable="false"
      show-icon
      :title="userError"
      class="block-gap"
    />

    <el-tabs v-model="activeTab">
      <el-tab-pane label="用户" name="user">
        <div class="toolbar">
          <el-input
            v-model.trim="userQuery.userName"
            placeholder="按账号名称查询"
            clearable
            class="toolbar-input"
            @keyup.enter="loadUsers"
            @clear="loadUsers"
          />
          <el-button type="primary" :loading="userLoading" @click="loadUsers">查询</el-button>
          <el-button :loading="userLoading" @click="resetUserQuery">重置</el-button>
        </div>

        <el-table v-loading="userLoading" :data="userRows" border>
          <el-table-column prop="userId" label="用户ID" width="100" />
          <el-table-column prop="userName" label="账号名称" min-width="180" />
          <el-table-column prop="nickName" label="昵称" min-width="140" />
          <el-table-column prop="email" label="邮箱" min-width="180" />
          <el-table-column label="状态" width="120">
            <template #default="scope">
              <el-switch
                :model-value="scope.row.status === '0'"
                :loading="statusSaving === scope.row.userId"
                active-text="正常"
                inactive-text="停用"
                inline-prompt
                @change="(value: string | number | boolean) => toggleUserStatus(scope.row, value)"
              />
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="180" />
        </el-table>

        <el-pagination
          v-model:current-page="userQuery.pageNum"
          v-model:page-size="userQuery.pageSize"
          class="pager"
          :page-sizes="[10, 20, 50]"
          :total="userTotal"
          layout="total, sizes, prev, pager, next"
          @size-change="loadUsers"
          @current-change="loadUsers"
        />
      </el-tab-pane>

      <el-tab-pane label="角色" name="role">
        <el-alert
          v-if="roleError"
          type="warning"
          :closable="false"
          show-icon
          :title="roleError"
          class="block-gap"
        />

        <el-table v-loading="roleLoading" :data="roleRows" border>
          <el-table-column prop="roleId" label="角色ID" width="100" />
          <el-table-column prop="roleName" label="角色名称" min-width="140" />
          <el-table-column prop="roleKey" label="权限字符" min-width="140" />
          <el-table-column prop="roleSort" label="显示顺序" width="110" />
          <el-table-column label="状态" width="110">
            <template #default="scope">
              <el-tag :type="scope.row.status === '0' ? 'success' : 'info'">
                {{ scope.row.status === '0' ? '正常' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="180" />
          <el-table-column prop="remark" label="备注" min-width="200" />
        </el-table>

        <el-pagination
          v-model:current-page="roleQuery.pageNum"
          v-model:page-size="roleQuery.pageSize"
          class="pager"
          :page-sizes="[10, 20, 50]"
          :total="roleTotal"
          layout="total, sizes, prev, pager, next"
          @size-change="loadRoles"
          @current-change="loadRoles"
        />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { changeUserStatus, listUser } from '@/api/system/user'
import type { UserInfoObj } from '@/api/system/user'
import { listRole } from '@/api/system/role'
import type { RoleObj } from '@/api/system/role'
import type { QueryParam } from '@/api/form'
import { describeAdminApiError } from './errorText'

type UserQuery = QueryParam & { userName?: string }
type RoleQuery = QueryParam & { roleName?: string }

const activeTab = ref('user')

const userQuery = reactive<UserQuery>({ pageNum: 1, pageSize: 10, userName: '' })
const userRows = ref<UserInfoObj[]>([])
const userTotal = ref(0)
const userLoading = ref(false)
const userError = ref('')
const statusSaving = ref('')

const roleQuery = reactive<RoleQuery>({ pageNum: 1, pageSize: 10, roleName: '' })
const roleRows = ref<RoleObj[]>([])
const roleTotal = ref(0)
const roleLoading = ref(false)
const roleError = ref('')

// 注：/system/user/list 只返回 sys_user 主体，不返回每个用户的角色明细，
// 所以用户表格里刻意不做「角色」列——宁可少一列，也不拿猜的或示例数据填。

async function loadUsers() {
  userLoading.value = true
  userError.value = ''
  try {
    // listUser 的形参类型是 UserInfoObj & QueryParam（把 userId 也标成必填），
    // 但查询接口只吃过滤条件 + 分页，userId 不参与查询，这里显式断言并保持后端契约不变。
    const res = await listUser({ ...userQuery } as UserInfoObj & QueryParam)
    if (res.code === 200) {
      userRows.value = res.rows || []
      userTotal.value = res.total || 0
    } else {
      userRows.value = []
      userTotal.value = 0
      userError.value = res.msg || '查询用户列表失败'
    }
  } catch (error) {
    userRows.value = []
    userTotal.value = 0
    userError.value = describeAdminApiError(error, 'system:user:list')
  } finally {
    userLoading.value = false
  }
}

function resetUserQuery() {
  userQuery.userName = ''
  userQuery.pageNum = 1
  loadUsers()
}

async function toggleUserStatus(row: UserInfoObj, value: string | number | boolean) {
  const nextStatus = value ? '0' : '1'
  statusSaving.value = row.userId
  try {
    const res = await changeUserStatus(row.userId, nextStatus)
    if (res.code === 200) {
      row.status = nextStatus
      ElMessage.success(nextStatus === '0' ? '已启用该账号' : '已停用该账号')
    } else {
      ElMessage.error(res.msg || '状态修改失败')
    }
  } catch (error) {
    ElMessage.error(describeAdminApiError(error, 'system:user:edit'))
  } finally {
    statusSaving.value = ''
  }
}

async function loadRoles() {
  roleLoading.value = true
  roleError.value = ''
  try {
    // 同上：roleId 只是列表项主键，不是查询条件。
    const res = await listRole({ ...roleQuery } as RoleObj & QueryParam)
    if (res.code === 200) {
      roleRows.value = res.rows || []
      roleTotal.value = res.total || 0
    } else {
      roleRows.value = []
      roleTotal.value = 0
      roleError.value = res.msg || '查询角色列表失败'
    }
  } catch (error) {
    roleRows.value = []
    roleTotal.value = 0
    roleError.value = describeAdminApiError(error, 'system:role:list')
  } finally {
    roleLoading.value = false
  }
}

onMounted(() => {
  loadUsers()
  loadRoles()
})
</script>

<style scoped>
.page-title {
  margin: 0 0 8px;
  font-size: 22px;
  font-weight: 600;
  color: #2c3e50;
}

.subtitle {
  margin: 0 0 16px;
  font-size: 13px;
  color: #606266;
}

.toolbar {
  display: flex;
  gap: 12px;
  margin-bottom: 14px;
}

.toolbar-input {
  max-width: 260px;
}

.block-gap {
  margin-bottom: 14px;
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.role-tag {
  margin-right: 6px;
}
</style>
