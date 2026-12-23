<template>
  <div class="appointment-management medical-page">
    <MedicalPageHeader title="挂号预约" description="查看并管理患者的预约记录。已完成预约只读；未完成预约可编辑、完成后支持删除。" />
    <div class="medical-search appointment-search">
      <el-input v-model="appointmentId" placeholder="请输入挂号预约编号" clearable class="search-input" @keyup.enter="handleSearch" />
      <el-button type="primary" class="search-btn" @click="handleSearch">搜索挂号预约</el-button>
      <el-button type="danger" plain class="search-button" :disabled="!selectedRows.length" @click="handleBatchDelete">
        批量删除
      </el-button>
      <span class="medical-search__summary">共 {{ total }} 条预约</span>
    </div>
    <el-card shadow="never" class="medical-panel medical-panel--table">
        <el-table :data="tableData" border class="medical-data" style="width: 100%" @selection-change="handleSelectionChange">
      <el-table-column type="selection" width="44" />
      <el-table-column prop="patientName" label="患者姓名" min-width="98" />
      <!-- <el-table-column prop="patient" label="患者地址" width="120" /> -->
      <el-table-column prop="appointmentId" label="预约编号" min-width="96" />
      <el-table-column label="医院 / 科室" min-width="146">
        <template #default="scope">
          <div class="medical-cell-stack">
            <span class="medical-cell-primary">{{ scope.row.hospitalName }}</span>
            <span class="medical-cell-secondary">科室：{{ scope.row.department }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="doctorName" label="医生姓名" min-width="96" />
      <!-- <el-table-column prop="doctor" label="医生地址" width="120" /> -->
      <el-table-column prop="remark" label="备注" min-width="144" show-overflow-tooltip />
      <el-table-column prop="createTime" label="挂号预约时间" min-width="168">
        <template #default="scope">
          <span class="medical-cell-date">{{ scope.row.createTime }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="isCompleted" label="预约状态" width="102">
        <template #default="scope">
          <el-tag :type="scope.row.isCompleted ? 'success' : 'warning'">
            {{ scope.row.isCompleted ? "已完成" : "未完成" }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="182" fixed="right">
        <template #default="scope">
          <div class="medical-table-actions">
            <el-button type="primary" link @click="handleCompleteAppointment(scope.row)">完成</el-button>
            <el-button type="primary" link @click="EditAppointment(scope.row)">{{ scope.row.isCompleted ? "查看" : "编辑" }}</el-button>
            <el-button type="danger" link :disabled="!scope.row.isCompleted" @click="handleDeleteAppointment(scope.row)">删除</el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>
    <div class="pagination">
      <span class="medical-table-scroll-hint">可左右滚动查看全部字段</span>
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[10, 20, 30, 50]"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </div>
    </el-card>
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="min(680px, calc(100vw - 32px))">
      <div v-if="viewOnly" class="dialog-note">已完成预约仅支持查看；需要修改时，请联系管理员或患者重新预约。</div>
      <el-descriptions :column="2" border>
        <el-descriptions-item label="挂号预约编号">
          <el-input v-model="appointmentForm.appointmentId" :disabled="true" />
        </el-descriptions-item>
        <el-descriptions-item label="患者姓名">
          <el-input v-model="appointmentForm.patientName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="医生姓名">
          <el-input v-model="appointmentForm.doctorName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="医院名称">
          <el-input v-model="appointmentForm.hospitalName" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="挂号预约科室">
          <el-input v-model="appointmentForm.department" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="挂号预约时间">
          <el-input v-model="appointmentForm.createTime" :disabled="viewOnly" />
        </el-descriptions-item>
        <el-descriptions-item label="状态">{{ appointmentForm.isCompleted ? "已完成" : "未完成" }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="2">
          <el-input v-model="appointmentForm.remark" type="textarea" :rows="3" :disabled="viewOnly" />
        </el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <span class="dialog-footer">
          <el-button @click="dialogVisible = false">关闭</el-button>
          <el-button v-if="!viewOnly" type="primary" @click="saveAppointment">保存</el-button>
        </span>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { getSickAppointment, getAppointmentsList, completeAppointment, updateAppointment, deleteAppointment as apiDeleteAppointment } from "../../api/medical";
const dialogVisible = ref(false);
const dialogTitle = ref("挂号预约详情");
const viewOnly = ref(true);
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
const tableData = ref<any[]>([]);
const selectedRows = ref<any[]>([]);
const isDeleting = ref(false);

const appointmentForm = reactive({
  appointmentId: "",
  patientName: "",
  patient: "",
  doctorName: "",
  doctor: "",
  hospitalName: "",
  department: "",
  remark: "",
  createTime: 0,
  isCompleted: false,
});
const appointmentId = ref();

const handleSearch = async () => {
  if (!appointmentId.value) {
    ElMessage.error("请输入挂号预约编号");
    return;
  }
  try {
    const response = await getSickAppointment(appointmentId.value);
    if (response.code == 200) {
      appointmentForm.appointmentId = response.appointmentId.toString();
      appointmentForm.patientName = response.patientName;
      appointmentForm.doctorName = response.doctorName;
      appointmentForm.hospitalName = response.hospitalName;
      appointmentForm.department = response.department;
      appointmentForm.createTime = response.createTime;
      appointmentForm.isCompleted = response.isCompleted;
      appointmentForm.remark = response.remark;
      tableData.value = [response];
      dialogVisible.value = true;
    } else {
      ElMessage.error(response.msg);
    }
  } catch (error) {
    ElMessage.error("搜索失败");
  }
};

const EditAppointment = (row: any) => {
  appointmentForm.appointmentId = row.appointmentId;
  appointmentForm.patient = row.patient;
  appointmentForm.doctor = row.doctor;
  appointmentForm.patientName = row.patientName;
  appointmentForm.appointmentId = row.appointmentId;
  appointmentForm.department = row.department;
  appointmentForm.hospitalName = row.hospitalName;
  appointmentForm.doctorName = row.doctorName;
  appointmentForm.createTime = row.createTime;
  appointmentForm.isCompleted = row.isCompleted;
  appointmentForm.remark = row.remark;
  if (appointmentForm.isCompleted) {
    viewOnly.value = true;
  } else {
    viewOnly.value = false;
  }
  dialogVisible.value = true;
};

const saveAppointment = async () => {
  try {
    // 将日期字符串转换为时间戳或ISO格式
    let appointmentTime: any = appointmentForm.createTime;

    // 如果是字符串格式且不是ISO格式，则转换为时间戳
    if (typeof appointmentTime === "string" && appointmentTime.indexOf("T") === -1) {
      const date = new Date(appointmentTime);
      if (!isNaN(date.getTime())) {
        appointmentTime = date.getTime();
      }
    }

    const response = await updateAppointment(
      parseInt(appointmentForm.appointmentId),
      appointmentForm.hospitalName,
      appointmentForm.department,
      appointmentForm.remark,
      appointmentTime
    );
    if (response.code === 200) {
      ElMessage.success("挂号预约保存成功");
    } else {
      ElMessage.error("挂号预约保存失败!");
    }
    dialogVisible.value = false;
    getAppointmentInfoByDoctor();
  } catch (error) {
    ElMessage.error("保存挂号预约失败");
  }
};

const handleSizeChange = (val: number) => {
  pageSize.value = val;
  getAppointmentInfoByDoctor(); // 重新获取数据
};

const handleCurrentChange = (val: number) => {
  currentPage.value = val;
  getAppointmentInfoByDoctor(); // 重新获取数据
};

const handleCompleteAppointment = (row: any) => {
  ElMessageBox.confirm("确认完成此挂号预约?", "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  })
    .then(async () => {
      try {
        const appointmentId = parseInt(row.appointmentId);
        if (isNaN(appointmentId)) {
          ElMessage.error("无效的预约ID");
          return;
        }
        await completeAppointment(appointmentId);
        ElMessage.success("预约已完成");
        getAppointmentInfoByDoctor();
      } catch (error) {
        console.error("完成预约失败:", error);
        ElMessage.error("操作失败，请稍后重试");
      }
    })
    .catch(() => {
      // 用户取消操作
    });
};

// const doctor = localStorage.getItem('accountAddress') || '{}';

const formatDateTime = (timestamp: any) => {
  // 处理无效或空值
  if (!timestamp) {
    return "未设置时间";
  }

  let dateValue: number;

  // 处理不同类型的时间戳
  if (typeof timestamp === "number") {
    dateValue = timestamp;
  } else if (typeof timestamp === "string") {
    // 尝试将字符串解析为数字
    const parsedNum = parseInt(timestamp);
    if (!isNaN(parsedNum)) {
      dateValue = parsedNum;
    } else {
      // 尝试作为日期字符串解析
      dateValue = new Date(timestamp).getTime();
      // 检查是否为有效日期
      if (isNaN(dateValue)) {
        return "无效时间格式";
      }
    }
  } else {
    return "无效时间格式";
  }

  // 其余格式化代码保持不变
  const date = new Date(dateValue);

  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  const hours = String(date.getHours()).padStart(2, "0");
  const minutes = String(date.getMinutes()).padStart(2, "0");
  const seconds = String(date.getSeconds()).padStart(2, "0");

  return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
};

const handleDeleteAppointment = async (row: any) => {
  if (!row.isCompleted) {
    ElMessage.warning("只能删除已完成的预约");
    return;
  }

  ElMessageBox.confirm("确认删除此预约?", "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  }).then(async () => {
    try {
      const appointmentId = parseInt(row.appointmentId);
      const response = await apiDeleteAppointment(appointmentId);

      if (response.code === 200) {
        ElMessage.success("删除成功");
        getAppointmentInfoByDoctor();
      } else {
        ElMessage.error(response.msg || "删除失败");
      }
    } catch (error) {
      ElMessage.error("删除失败");
    }
  });
};

const getAppointmentInfoByDoctor = async () => {
  try {
    const response = await getAppointmentsList();

    console.log(response);
    const records = response;
    const totalCount = records.length;

    const parsedData = records.map((item: any) => {
      // 优先使用创建时间作为挂号预约的固定时间
      const appointmentTime = item.createTime || item.time;
      console.log("Original appointment time:", appointmentTime);

      return {
        ...item,
        createTime: formatDateTime(appointmentTime),
      };
    });

    tableData.value = parsedData;
    total.value = totalCount;
  } catch (error) {
    ElMessage.error("获取数据失败");
  }
};

// 处理表格多选
const handleSelectionChange = (selection: any[]) => {
  selectedRows.value = selection;
};

// 批量删除
const handleBatchDelete = () => {
  if (selectedRows.value.length === 0) {
    ElMessage.warning("请选择要删除的预约");
    return;
  }

  // 过滤出已完成的预约
  const completedAppointments = selectedRows.value.filter((row) => row.isCompleted);
  if (completedAppointments.length === 0) {
    ElMessage.warning("只能删除已完成的预约");
    return;
  }

  if (isDeleting.value) {
    ElMessage.warning("正在处理删除请求，请稍候...");
    return;
  }

  ElMessageBox.confirm(`确定要删除选中的 ${completedAppointments.length} 条已完成的预约记录吗？`, "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  })
    .then(async () => {
      isDeleting.value = true;
      const failedDeletions: number[] = [];

      try {
        // 串行处理删除请求
        for (const row of completedAppointments) {
          let retryCount = 0;
          const maxRetries = 3;

          while (retryCount < maxRetries) {
            try {
              await apiDeleteAppointment(row.appointmentId);
              // 增加延迟时间到1秒
              await new Promise((resolve) => setTimeout(resolve, 1000));
              break; // 如果成功，跳出重试循环
            } catch (error) {
              retryCount++;
              if (retryCount === maxRetries) {
                console.error(`删除预约 ${row.appointmentId} 失败，已重试${maxRetries}次:`, error);
                failedDeletions.push(row.appointmentId);
              } else {
                // 如果失败且还有重试机会，等待2秒后重试
                await new Promise((resolve) => setTimeout(resolve, 2000));
              }
            }
          }
        }

        if (failedDeletions.length === 0) {
          ElMessage.success("批量删除成功");
        } else {
          ElMessage.warning(`部分删除成功，${failedDeletions.length} 条记录删除失败，请稍后重试`);
        }

        // 等待一段时间后再刷新列表
        await new Promise((resolve) => setTimeout(resolve, 1000));
        getAppointmentInfoByDoctor(); // 刷新列表
        selectedRows.value = []; // 清空选中项
      } catch (error) {
        ElMessage.error("批量删除失败，请稍后重试");
        console.error("批量删除失败:", error);
      } finally {
        isDeleting.value = false;
      }
    })
    .catch(() => {
      // 用户取消删除操作
    });
};

onMounted(() => {
  getAppointmentInfoByDoctor();
});
</script>

<style scoped>
.appointment-search .search-input {
  flex: 1 1 240px;
  width: 300px;
}

.appointment-search .medical-search__summary {
  margin-left: auto;
}

.appointment-search .search-btn,
.appointment-search .search-button {
  margin-left: 0;
}

.appointment-management .medical-table-actions .el-button {
  margin-left: 0;
  padding-left: 0;
  padding-right: 0;
}

.appointment-management .el-dialog .el-descriptions__cell {
  vertical-align: top;
}

.appointment-management .el-dialog .el-textarea {
  width: 100%;
}

.appointment-management :deep(.el-descriptions__label) {
  width: 140px;
}

.dialog-note {
  margin-bottom: 14px;
  padding: 10px 12px;
  border: 1px solid var(--medical-border);
  border-radius: var(--medical-radius-md);
  background: var(--medical-surface-subtle);
  color: var(--medical-text-secondary);
  font-size: 13px;
  line-height: 22px;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

@media (max-width: 720px) {
  .appointment-search .medical-search__summary {
    margin-left: 0;
  }

  .appointment-management :deep(.el-dialog__body) {
    padding: 16px;
  }

  .appointment-management :deep(.el-descriptions__body .el-descriptions__table) {
    display: block;
    overflow-x: auto;
  }
}
</style>
