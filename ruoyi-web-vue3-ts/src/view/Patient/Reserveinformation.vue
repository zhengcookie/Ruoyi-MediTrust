<template>
  <div class="reserve-info medical-page">
    <MedicalPageHeader title="挂号预约" description="查看个人预约记录，选择医院、科室和医生提交新的挂号预约。" />
    <div class="medical-search appointment-search">
      <el-input v-model="searchText" placeholder="请输入挂号预约编号" clearable @keyup.enter="handleSearch" />
      <el-button type="primary" @click="handleSearch">搜索挂号预约</el-button>
      <el-button type="primary" plain @click="showRegisterDialog">我要挂号</el-button>
      <el-button type="danger" plain :disabled="!selectedRows.length" @click="handleBatchDelete">批量删除</el-button>
      <span class="medical-search__summary">共 {{ total }} 条预约</span>
    </div>
    <section class="medical-panel medical-panel--table" aria-label="挂号预约列表">
      <el-table :data="tableData" border class="medical-data" style="width: 100%" @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="44" />
        <el-table-column prop="appointmentId" label="预约编号" min-width="96" />
        <el-table-column prop="patientName" label="患者姓名" min-width="98" />
        <el-table-column prop="createTime" label="预约时间" min-width="160">
          <template #default="scope">
            <span class="medical-cell-date">{{ scope.row.createTime }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="doctorName" label="医生姓名" min-width="96" />
        <el-table-column label="医院 / 科室" min-width="138">
          <template #default="scope">
            <div class="medical-cell-stack">
              <span class="medical-cell-primary">{{ scope.row.hospitalName }}</span>
              <span class="medical-cell-secondary">科室：{{ scope.row.department }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="isCompleted" label="预约状态" width="96">
          <template #default="scope">
            <el-tag :type="scope.row.isCompleted === '已完成' ? 'success' : 'warning'">
              {{ scope.row.isCompleted }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="病情描述" min-width="148" show-overflow-tooltip />
        <el-table-column label="操作" fixed="right" width="168">
          <template #default="scope">
            <div class="medical-table-actions">
              <el-button type="primary" link @click="showModalDialog(scope.row)">预约详情</el-button>
              <el-button type="danger" link :disabled="scope.row.isCompleted === '已完成'" @click="cancelAppointment(scope.row)">取消预约</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div class="medical-pagination">
        <span class="medical-table-scroll-hint">可左右滚动查看全部字段</span>
        <el-pagination
          v-model:current-page="currentPage"
          v-model:page-size="pageSize"
          :page-sizes="[10, 15, 20]"
          :total="total"
          layout="total, sizes, prev, pager, next"
          @size-change="handleSizeChange"
          @current-change="handleCurrentChange"
        />
      </div>
    </section>

    <el-dialog v-model="dialogVisible" title="挂号预约详情" width="min(760px, calc(100vw - 32px))" :before-close="handleClose">
      <div v-loading="loading" class="appointment-details">
        <h2 class="hospital-title">{{ patientInfo.hospitalName }}</h2>
        <h3 class="record-type">挂号预约信息单</h3>
        <el-descriptions :column="compactDialog ? 1 : 2" border class="appointment-descriptions">
          <el-descriptions-item label="编号">{{ patientInfo.appointmentId }}</el-descriptions-item>
          <el-descriptions-item label="患者姓名">{{ patientInfo.patientName }}</el-descriptions-item>
          <el-descriptions-item label="挂号预约医生">{{ patientInfo.doctorName }}</el-descriptions-item>
          <el-descriptions-item label="医院名称">{{ patientInfo.hospitalName }}</el-descriptions-item>
          <el-descriptions-item label="挂号预约科室">{{ patientInfo.department }}</el-descriptions-item>
          <el-descriptions-item label="挂号预约时间">{{ patientInfo.createTime }}</el-descriptions-item>

          <el-descriptions-item label="挂号预约状态">{{ patientInfo.isCompleted }}</el-descriptions-item>
        </el-descriptions>

        <el-card class="record-content" shadow="never">
          <el-descriptions direction="vertical" :column="1" border>
            <el-descriptions-item label="病情描述">{{ patientInfo.remark }}</el-descriptions-item>
          </el-descriptions>
        </el-card>

        <div class="print-time">打印时间: {{ new Date().toLocaleDateString() }}</div>
      </div>
      <template #footer>
        <span class="dialog-footer">
          <el-button @click="handleClose">关闭</el-button>
          <el-button type="primary" @click="printAppointment">打印挂号预约单</el-button>
        </span>
      </template>
    </el-dialog>

    <el-dialog v-model="registerDialogVisible" title="挂号预约" width="min(840px, calc(100vw - 32px))">
      <el-form ref="formRef" :model="formData" :rules="rules" label-width="120px" class="form-container medical-intake-form">
        <div class="form-card">
          <div class="form-row">
            <el-form-item label="医院名称：" required prop="hospitalName">
              <el-autocomplete
                v-model="formData.hospitalName"
                :fetch-suggestions="queryHospitals"
                placeholder="请输入或选择医院"
                :trigger-on-focus="true"
                clearable
                class="form-select"
                @select="handleHospitalSelect"
              ></el-autocomplete>
            </el-form-item>
            <el-form-item label="挂号科室：" required prop="department">
              <el-autocomplete
                v-model="formData.department"
                :fetch-suggestions="queryDepartments"
                placeholder="请输入或选择科室"
                :trigger-on-focus="true"
                clearable
                class="form-select"
                @select="handleDepartmentSelect"
              ></el-autocomplete>
            </el-form-item>

            <el-form-item label="医生姓名：" required prop="doctorName">
              <el-autocomplete
                v-model="formData.doctorName"
                :fetch-suggestions="queryDoctorNames"
                placeholder="请输入医生姓名"
                :trigger-on-focus="true"
                clearable
                class="form-select"
                @select="handleDoctorSelect"
                @focus="onDoctorInputFocus"
              ></el-autocomplete>
            </el-form-item>
          </div>

          <div class="form-row">
            <el-form-item label="挂号时间：" required prop="createTime">
              <el-date-picker
                v-model="formData.createTime"
                type="datetime"
                placeholder="选择日期时间"
                class="form-date-picker"
                :disabled-date="disabledDate"
                :disabled-time="disabledTime"
              ></el-date-picker>
            </el-form-item>
          </div>

          <div class="form-row">
            <el-form-item label="病情描述：" prop="remark">
              <el-input v-model="formData.remark" type="textarea" placeholder="请输入病情描述（选填）" :rows="3" class="form-textarea"></el-input>
            </el-form-item>
          </div>
        </div>
      </el-form>
      <template #footer>
        <span class="dialog-footer">
          <el-button @click="registerDialogVisible = false">取消</el-button>
          <el-button type="primary" @click="handleRegister">确认挂号</el-button>
        </span>
      </template>
    </el-dialog>

    <el-dialog v-model="confirmDialogVisible" title="挂号预约信息确认" width="min(620px, calc(100vw - 32px))" :before-close="handleConfirmClose">
      <el-descriptions :column="1" border class="confirmation-descriptions">
        <el-descriptions-item label="病人地址">{{ formData.patientName }}</el-descriptions-item>
        <el-descriptions-item label="医院名称">{{ formData.hospitalName }}</el-descriptions-item>
        <el-descriptions-item label="科室">{{ formData.department }}</el-descriptions-item>
        <el-descriptions-item label="医生">{{ formData.doctorName }}</el-descriptions-item>
        <el-descriptions-item label="挂号预约时间">{{ formData.createTime }}</el-descriptions-item>
        <el-descriptions-item label="病情描述">{{ formData.remark }}</el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <span class="dialog-footer">
          <el-button @click="confirmDialogVisible = false">取消</el-button>
          <el-button type="primary" @click="confirmAppointment">确认挂号预约</el-button>
        </span>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import type { FormInstance } from "element-plus";
import MedicalPageHeader from "@/components/MedicalPageHeader.vue";
import { useMediaQuery } from "@/utils/responsive";
import {
  getSickAppointment,
  getAppointmentsList,
  deleteAppointment as apiDeleteAppointment,
  createAppointment,
  getAllDoctorsName,
  getHospitals,
  getDepartments,
} from "../../api/medical";

const searchText = ref("");
const dialogVisible = ref(false);
const compactDialog = useMediaQuery("(max-width: 600px)");
const registerDialogVisible = ref(false);
const confirmDialogVisible = ref(false);
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
const loading = ref(false);
const tableData = ref<any[]>([]);
const formRef = ref<FormInstance>();
const selectedRows = ref<any[]>([]);
const isDeleting = ref(false);

const userId = parseInt(localStorage.getItem("userId") || "0");
const accountAddress = localStorage.getItem("accountAddress") || "";
const name = localStorage.getItem("name") || "";

// 预约详情信息
const patientInfo = reactive({
  patientName: "",
  appointmentId: 0,
  hospitalName: "",
  department: "",
  doctorName: "",
  createTime: "",
  isCompleted: "",
  remark: "",
});

// 新建预约表单数据
const formData = reactive({
  patientName: name,
  patient: accountAddress,
  doctorId: 0,
  doctorName: "",
  doctor: "",
  hospitalId: 0,
  hospitalName: "",
  departmentId: 0,
  department: "",
  createTime: "",
  remark: "",
});

// 医院 / 科室字典（T2：优先使用稳定 ID，接口不可用时回退内置名称列表）
const hospitalDict = ref<{ id: number; value: string; label: string }[]>([]);
const departmentDict = ref<{ id: number; value: string; label: string }[]>([]);

const fetchHospitals = async () => {
  try {
    const list = await getHospitals();
    if (Array.isArray(list) && list.length > 0) {
      hospitalDict.value = list.map((h) => ({ id: h.hospitalId, value: h.hospitalName, label: h.hospitalName }));
    }
  } catch (error) {
    console.warn("医院字典加载失败，回退内置列表", error);
  }
};

const fetchDepartments = async (hospitalId: number) => {
  departmentDict.value = [];
  if (!hospitalId) return;
  try {
    const list = await getDepartments(hospitalId);
    if (Array.isArray(list)) {
      departmentDict.value = list.map((d) => ({ id: d.departmentId, value: d.departmentName, label: d.departmentName }));
    }
  } catch (error) {
    console.warn("科室字典加载失败，回退内置列表", error);
  }
};

// 表单验证规则
const rules = {
  doctorName: [{ required: true, message: "请输入医生姓名", trigger: "blur" }],

  hospitalName: [{ required: true, message: "请输入医院名称", trigger: "blur" }],
  department: [{ required: true, message: "请选择科室", trigger: "blur" }],
  createTime: [{ required: true, message: "请选择挂号预约时间", trigger: "blur" }],
  remark: [{ required: true, message: "请输入病情描述", trigger: "blur" }],
};

// 存储所有医生信息
const doctorsList = ref<{ doctorId: number; doctorName: string }[]>([]);

// 常见医院列表
const hospitalOptions = [
  { value: "北京协和医院", label: "北京协和医院" },
  { value: "首都医科大学附属北京天坛医院", label: "首都医科大学附属北京天坛医院" },
  { value: "北京大学第一医院", label: "北京大学第一医院" },
  { value: "北京大学人民医院", label: "北京大学人民医院" },
  { value: "北京大学第三医院", label: "北京大学第三医院" },
  { value: "中国医学科学院北京协和医院", label: "中国医学科学院北京协和医院" },
  { value: "中国医学科学院肿瘤医院", label: "中国医学科学院肿瘤医院" },
  { value: "首都医科大学附属北京友谊医院", label: "首都医科大学附属北京友谊医院" },
  { value: "首都医科大学宣武医院", label: "首都医科大学宣武医院" },
  { value: "北京中医药大学东直门医院", label: "北京中医药大学东直门医院" },
  { value: "复旦大学附属中山医院", label: "复旦大学附属中山医院" },
  { value: "复旦大学附属华山医院", label: "复旦大学附属华山医院" },
  { value: "上海交通大学医学院附属瑞金医院", label: "上海交通大学医学院附属瑞金医院" },
  { value: "上海交通大学医学院附属仁济医院", label: "上海交通大学医学院附属仁济医院" },
  { value: "中山大学附属第一医院", label: "中山大学附属第一医院" },
];

// 查询过滤医院
const queryHospitals = (queryString: string, callback: (suggestions: any[]) => void) => {
  // 优先字典（带稳定 ID），字典为空时回退内置名称列表
  const source = hospitalDict.value.length > 0 ? hospitalDict.value : hospitalOptions;
  if (!queryString) {
    callback(source);
    return;
  }
  const results = source.filter((hospital) => hospital.value.toLowerCase().includes(queryString.toLowerCase()));
  callback(results);
};

// 选择医院处理：记录稳定 ID，并加载该院科室
const handleHospitalSelect = (item: any) => {
  formData.hospitalName = item.value;
  formData.hospitalId = item.id || 0;
  formData.department = "";
  formData.departmentId = 0;
  fetchDepartments(formData.hospitalId);
};

// 科室选项列表
const departmentOptions = [
  { value: "内科", label: "内科" },
  { value: "外科", label: "外科" },
  { value: "妇产科", label: "妇产科" },
  { value: "儿科", label: "儿科" },
  { value: "眼科", label: "眼科" },
  { value: "口腔科", label: "口腔科" },
  { value: "耳鼻喉科", label: "耳鼻喉科" },
  { value: "皮肤科", label: "皮肤科" },
  { value: "神经科", label: "神经科" },
  { value: "精神心理科", label: "精神心理科" },
  { value: "肿瘤科", label: "肿瘤科" },
  { value: "中医科", label: "中医科" },
  { value: "急诊科", label: "急诊科" },
  { value: "检验科", label: "检验科" },
  { value: "放射科", label: "放射科" },
  { value: "麻醉科", label: "麻醉科" },
  { value: "整形科", label: "整形科" },
  { value: "营养科", label: "营养科" },
  { value: "康复科", label: "康复科" },
];

// 查询过滤科室
const queryDepartments = (queryString: string, callback: (suggestions: any[]) => void) => {
  const source = departmentDict.value.length > 0 ? departmentDict.value : departmentOptions;
  if (!queryString) {
    callback(source);
    return;
  }
  const results = source.filter((dept) => dept.value.toLowerCase().includes(queryString.toLowerCase()));
  callback(results);
};

// 选择科室处理
const handleDepartmentSelect = (item: any) => {
  formData.department = item.value;
  formData.departmentId = item.id || 0;
};

// 在输入框获得焦点时也尝试加载数据
const onDoctorInputFocus = () => {
  console.log("医生输入框获得焦点");
  if (doctorsList.value.length === 0) {
    console.log("尝试加载医生列表...");
    fetchDoctorNames();
  }
};

// 获取所有医生姓名
const fetchDoctorNames = async () => {
  console.log("开始获取医生列表...");

  try {
    const response = await getAllDoctorsName();
    console.log("API返回原始数据:", response);

    if (response && Array.isArray(response) && response.length > 0) {
      doctorsList.value = response.map((doctor: any) => ({
        doctorId: doctor.doctorId,
        doctorName: doctor.doctorName,
      }));
      console.log("获取医生列表成功，数量:", doctorsList.value.length);
      return Promise.resolve(response);
    } else {
      console.warn("API未返回医生数据");
      doctorsList.value = [];
      return Promise.resolve([]);
    }
  } catch (error) {
    console.error("获取医生列表失败", error);
    doctorsList.value = [];
    return Promise.resolve([]);
  }
};

// 查询过滤医生姓名
const queryDoctorNames = (queryString: string, callback: (suggestions: any[]) => void) => {
  console.log("查询医生，查询字符串:", queryString, "当前列表长度:", doctorsList.value.length);

  // 如果列表为空或长度为0，使用测试数据
  if (!doctorsList.value || doctorsList.value.length === 0) {
    console.log("医生列表为空，尝试加载...");
    fetchDoctorNames().then(() => {
      console.log("加载后过滤医生");
      filterDoctors(queryString, callback);
    });
  } else {
    console.log("使用现有医生列表过滤");
    filterDoctors(queryString, callback);
  }
};

// 过滤医生数据
const filterDoctors = (queryString: string, callback: (suggestions: any[]) => void) => {
  console.log("过滤医生，输入字符:", queryString);

  // 没有医生数据就返回空建议，绝不编造医生
  if (!doctorsList.value || doctorsList.value.length === 0) {
    callback([]);
    return;
  }

  // 如果查询字符串为空或未定义，返回所有医生
  if (!queryString) {
    const allDoctors = doctorsList.value.map((doctor) => ({
      value: doctor.doctorName,
      id: doctor.doctorId || 0,
      label: doctor.doctorName,
    }));
    console.log("返回所有医生:", allDoctors.length);
    callback(allDoctors);
    return;
  }

  // 对医生名进行过滤，支持单个字符的匹配
  const results = doctorsList.value.filter((doctor) => {
    if (!doctor || !doctor.doctorName) return false;
    // 对医生名进行字符匹配，忽略大小写
    return doctor.doctorName.toLowerCase().includes(queryString.toLowerCase());
  });

  console.log("过滤后的结果数量:", results.length);

  // 转换为autocomplete所需格式
  const suggestions = results.map((doctor) => ({
    value: doctor.doctorName,
    id: doctor.doctorId || 0,
    label: doctor.doctorName,
  }));

  console.log("返回的医生建议列表:", JSON.stringify(suggestions));
  callback(suggestions);
};

// 选择医生处理
const handleDoctorSelect = (item: any) => {
  formData.doctorName = item.value;
  formData.doctorId = item.id || 0;
};

// 格式化时间戳为本地时间字符串
const formatDate = (timestamp: number): string => {
  if (!timestamp) return "";
  const date = new Date(timestamp);
  return date.toLocaleString();
};

const handleRegister = async () => {
  await submitForm();
};
// 搜索预约
const handleSearch = async () => {
  if (!searchText.value) {
    ElMessage.warning("请输入预约ID");
    return;
  }

  try {
    const appointmentId = parseInt(searchText.value);
    if (isNaN(appointmentId)) {
      ElMessage.error("预约ID必须是数字");
      return;
    }

    const response = await getSickAppointment(appointmentId);
    console.log("查询预约响应:", response.code); // 查看响应结构
    if (response) {
      patientInfo.patientName = response.patientName;
      patientInfo.appointmentId = response.appointmentId;
      patientInfo.department = response.department;
      patientInfo.hospitalName = response.hospitalName;
      patientInfo.doctorName = response.doctorName;
      patientInfo.createTime = formatDate(response.createTime);
      patientInfo.isCompleted = response.isCompleted ? "已完成" : "未完成";
      patientInfo.remark = response.remark;
      dialogVisible.value = true;
    } else {
      ElMessage.error("查询失败");
    }
  } catch (error) {
    ElMessage.error("查询失败");
  }
};

// 分页大小变化处理
const handleSizeChange = (val: number) => {
  pageSize.value = val;
  getAppointment();
};

// 页码变化处理
const handleCurrentChange = (val: number) => {
  currentPage.value = val;
  getAppointment();
};

// 显示预约详情弹窗
const showModalDialog = (row: any) => {
  dialogVisible.value = true;
  loading.value = true;
  Object.assign(patientInfo, row);
  loading.value = false;
};

// 取消预约
const cancelAppointment = (row: any) => {
  ElMessageBox.confirm("确定要取消该挂号预约吗？", "提示", {
    confirmButtonText: "确定",
    cancelButtonText: "取消",
    type: "warning",
  }).then(async () => {
    try {
      const response = await apiDeleteAppointment(row.appointmentId);
      console.log("取消预约响应:", response); // 查看响应结构
      if (response.code === 200) {
        ElMessage.success("取消成功");
        getAppointment();
      } else {
        ElMessage.error("取消失败");
      }
    } catch (error) {
      ElMessage.error("取消失败");
    }
  });
};

// 打印预约信息
// 打印预约信息
const printAppointment = () => {
  // 隐藏对话框内容以外的元素
  const printWindow = window.open("", "_blank");
  if (!printWindow) {
    ElMessage.error("请允许弹出窗口以打印预约单");
    return;
  }

  printWindow.document.write(`
    <html>
    <head>
      <title>挂号预约单</title>
      <style>
        @page { size: A4; margin: 2cm; }
        body { font-family: SimSun, sans-serif; }
        h1 { text-align: center; }
        table { width: 100%; border-collapse: collapse; }
        table, th, td { border: 1px solid black; }
        th, td { padding: 8px; text-align: left; }
        .remark { margin-top: 15px; border: 1px solid black; padding: 10px; }
      </style>
    </head>
    <body>
      <h1>${patientInfo.hospitalName}</h1>
      <h2 style="text-align:center">挂号预约信息单</h2>
      <table>
        <tr><th>编号</th><td>${patientInfo.appointmentId}</td></tr>
        <tr><th>患者姓名</th><td>${patientInfo.patientName}</td></tr>
        <tr><th>挂号预约医生</th><td>${patientInfo.doctorName}</td></tr>
        <tr><th>医院名称</th><td>${patientInfo.hospitalName}</td></tr>
        <tr><th>挂号预约科室</th><td>${patientInfo.department}</td></tr>
        <tr><th>挂号预约时间</th><td>${patientInfo.createTime}</td></tr>
        <tr><th>挂号预约状态</th><td>${patientInfo.isCompleted}</td></tr>
      </table>
      <div class="remark">
        <p><b>病情描述:</b></p>
        <p>${patientInfo.remark || "无"}</p>
      </div>
      <p style="text-align:right">打印时间: ${new Date().toLocaleString()}</p>
    </body>
    </html>
  `);

  printWindow.document.close();
  printWindow.onload = () => {
    printWindow.print();
    setTimeout(() => printWindow.close(), 500);
  };
};

// 关闭预约详情弹窗
const handleClose = () => {
  dialogVisible.value = false;
  Object.assign(patientInfo, {
    patientName: "",
    appointmentId: 0,
    hospitalName: "",
    department: "",
    doctorName: "",
    createTime: "",
    isCompleted: "",
    remark: "",
  });
};

// 获取所有预约列表
const getAppointment = async () => {
  try {
    const response = await getAppointmentsList();
    if (response) {
      // 数据处理
      const parsedData = response.map((item: any) => ({
        appointmentId: item.appointmentId,
        patientName: item.patientName,
        hospitalName: item.hospitalName,
        department: item.department,
        doctorName: item.doctorName,
        createTime: formatDate(item.createTime),
        isCompleted: item.isCompleted ? "已完成" : "未完成",
        remark: item.remark,
      }));

      tableData.value = parsedData;
      total.value = parsedData.length;
    }
  } catch (error) {
    console.error("获取预约列表失败", error);
  }
};

// 显示新建预约弹窗
const showRegisterDialog = () => {
  registerDialogVisible.value = true;
};

// 关闭确认预约弹窗
const handleConfirmClose = () => {
  confirmDialogVisible.value = false;
};

// 提交预约表单
const submitForm = async () => {
  if (!formRef.value) return;

  await formRef.value.validate((valid) => {
    if (valid) {
      confirmDialogVisible.value = true;
      registerDialogVisible.value = false;
    }
  });
};

// 确认创建预约
const confirmAppointment = async () => {
  if (!formRef.value) return;

  try {
    // 确保日期格式正确
    const timestamp = new Date(formData.createTime).getTime();

    const response = await createAppointment({
      doctorId: formData.doctorId || undefined,
      doctorName: formData.doctorName,
      hospitalId: formData.hospitalId || undefined,
      hospitalName: formData.hospitalName,
      departmentId: formData.departmentId || undefined,
      department: formData.department,
      remark: formData.remark,
      createdAt: timestamp,
    });

    if (response && response.code === 200) {
      ElMessage.success("挂号预约成功");
      confirmDialogVisible.value = false;
      getAppointment(); // 刷新预约列表
    } else {
      ElMessage.error("挂号预约失败！");
    }
  } catch (error) {
    ElMessage.error("提交请求失败");
    console.error(error);
  }
};

const disabledDate = (time: Date) => {
  return time.getTime() < Date.now() - 8.64e7;
};

const disabledTime = (date: Date) => {
  const now = new Date();
  if (date.getDate() === now.getDate() && date.getMonth() === now.getMonth() && date.getFullYear() === now.getFullYear()) {
    return {
      hours: Array.from({ length: now.getHours() }, (_, i) => i),
      minutes: date.getHours() === now.getHours() ? Array.from({ length: now.getMinutes() }, (_, i) => i) : [],
    };
  }
  return {
    hours: [],
    minutes: [],
  };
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
        getAppointment(); // 刷新列表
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

/* 
当前批量删除功能存在的问题：

1. 性能问题：
   - 串行处理导致总执行时间较长，特别是当选择大量记录时
   - 固定的延迟时间（1秒）可能不够灵活，应该根据后端处理能力动态调整
   - 重试机制可能导致单个记录的处理时间过长

2. 用户体验问题：
   - 没有显示删除进度，用户无法知道当前处理到第几条
   - 失败重试时没有给用户明确的反馈
   - 批量操作过程中用户无法取消单个删除操作

3. 错误处理问题：
   - 没有区分不同类型的错误（网络错误、权限错误、数据错误等）
   - 重试机制对所有错误都使用相同的策略
   - 失败记录没有提供重试的选项

4. 数据一致性问题：
   - 部分删除成功时，前端状态可能与后端不一致
   - 刷新列表时可能错过中间状态
   - 没有处理并发操作的情况

5. 安全性问题：
   - 没有对删除操作进行权限验证
   - 没有对删除数量进行限制
   - 没有记录删除操作的日志

建议改进方向：
1. 添加进度显示和取消功能
2. 实现更智能的重试策略
3. 添加操作日志记录
4. 优化错误处理和用户反馈
5. 考虑使用批量删除API而不是循环调用单个删除
*/

onMounted(() => {
  getAppointment();
  fetchHospitals();
});

const deleteAppointment = async (row: any) => {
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
        getAppointment();
      } else {
        ElMessage.error(response.msg || "删除失败");
      }
    } catch (error) {
      ElMessage.error("删除失败");
    }
  });
};
</script>

<style scoped>
.appointment-search .el-input {
  width: 280px;
  flex: 0 1 280px;
}

.appointment-search .medical-search__summary {
  margin-left: auto;
}

.hospital-title {
  margin: 0;
  color: var(--medical-text-strong);
  font-size: 18px;
  font-weight: 600;
  line-height: 28px;
}

.record-type {
  margin: 3px 0 14px;
  color: var(--medical-text-secondary);
  font-size: 13px;
  font-weight: 500;
  line-height: 22px;
}

.appointment-details .record-content {
  margin-top: 14px;
  border-color: var(--medical-border);
  border-radius: var(--medical-radius-md);
  box-shadow: none;
}

.appointment-details .record-content :deep(.el-card__body) {
  padding: 0;
}

.appointment-details .record-content :deep(.el-descriptions__table) {
  border: 0;
}

.print-time {
  margin-top: 12px;
  color: var(--medical-text-secondary);
  font-size: 12px;
  line-height: 20px;
  text-align: right;
}

.form-card {
  display: grid;
  gap: 0;
}

.form-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 24px;
}

.form-row:first-child .el-form-item:last-child:nth-child(odd) {
  grid-column: 1 / -1;
}

.form-select,
.form-date-picker,
.form-textarea {
  width: 100%;
}

.form-date-picker {
  max-width: 300px;
}

.confirmation-descriptions :deep(.el-descriptions__label) {
  width: 144px;
  white-space: nowrap;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

@media (max-width: 1000px) {
  .form-row {
    grid-template-columns: minmax(0, 1fr);
  }

  .form-row:first-child .el-form-item:last-child:nth-child(odd) {
    grid-column: auto;
  }
}

@media (max-width: 720px) {
  .appointment-search .el-input {
    width: 100%;
    flex-basis: 100%;
  }

  .appointment-search .medical-search__summary {
    margin-left: 0;
  }

  .medical-pagination {
    padding: 10px 8px;
  }

  .medical-pagination :deep(.el-pagination) {
    flex-wrap: wrap;
    justify-content: flex-start;
    width: 100%;
    gap: 6px 2px;
  }

  .medical-pagination :deep(.el-pagination__total) {
    margin-right: auto;
  }

  .medical-intake-form :deep(.el-form-item) {
    display: block;
  }

  .medical-intake-form :deep(.el-form-item__label) {
    width: auto !important;
    margin-bottom: 5px;
    text-align: left;
  }

  .medical-intake-form :deep(.el-form-item__content) {
    margin-left: 0 !important;
  }

  .form-date-picker {
    max-width: none;
  }

  .appointment-descriptions :deep(.el-descriptions__label),
  .confirmation-descriptions :deep(.el-descriptions__label) {
    width: 116px;
    white-space: nowrap;
  }
}
</style>
