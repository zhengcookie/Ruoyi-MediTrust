import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createApp, nextTick, type App as VueApp } from "vue";
import ElementPlus from "element-plus";

const api = vi.hoisted(() => ({
  getMedicalRecordByIdentityNumber: vi.fn(),
  getMedicalRecordList: vi.fn(),
  completeMedicalRecord: vi.fn(),
  createMedicalRecord: vi.fn(),
  updateMedicalRecord: vi.fn(),
  deleteMedicalRecord: vi.fn(),
  getAllPatientsName: vi.fn(),
  getAppointmentsList: vi.fn(),
  signMedicalRecord: vi.fn(),
  evidenceMedicalRecord: vi.fn(),
  verifyMedicalRecord: vi.fn(),
  getDiagnosisDictionary: vi.fn(),
}));

vi.mock("@/api/medical", () => api);

import MedicalRecords from "../MedicalRecords.vue";

const NOW = 1893456000000;
const editableRecord = {
  recordId: 11,
  appointmentId: 21,
  patientId: 31,
  doctorId: 41,
  hospitalId: 51,
  departmentId: 61,
  patientName: "测试患者",
  doctorName: "测试医生",
  hospitalName: "示例医院",
  department: "呼吸内科",
  registrationInfo: "复诊",
  pastMedicalHistory: "既往体健",
  currentMedicalHistory: "咳嗽三天",
  diagnoses: [{ diagnosisName: "急性上呼吸道感染", diagnosisCode: "J06.9", primary: true }],
  templateVersion: "outpatient-v1",
  canonicalVersion: 2,
  status: "DRAFT",
  versionNo: 1,
  isFilled: false,
  canEdit: true,
  createTime: 1790000000000,
};

async function settle() {
  await Promise.resolve();
  await nextTick();
  // Element Plus debounces the visible error state by 100ms.
  await new Promise((resolve) => setTimeout(resolve, 150));
  await nextTick();
}

function buttonNamed(root: ParentNode, label: string) {
  const button = Array.from(root.querySelectorAll("button")).find((item) => item.textContent?.trim() === label);
  if (!(button instanceof HTMLButtonElement)) throw new Error(`找不到按钮：${label}`);
  return button;
}

function dialogErrorMessages() {
  const dialog = document.body.querySelector(".el-dialog");
  if (!dialog) throw new Error("病历弹窗尚未渲染");
  return Array.from(dialog.querySelectorAll(".el-form-item__error")).map((item) => item.textContent?.trim());
}

describe("病历表单必填校验", () => {
  let mounted: VueApp | undefined;

  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem("name", "王医生");
    vi.stubGlobal(
      "ResizeObserver",
      class {
        observe = vi.fn();
        unobserve = vi.fn();
        disconnect = vi.fn();
      }
    );
    for (const fn of Object.values(api)) fn.mockReset();
    api.getMedicalRecordList.mockResolvedValue([editableRecord]);
    api.getMedicalRecordByIdentityNumber.mockResolvedValue({ ...editableRecord });
    api.getDiagnosisDictionary.mockResolvedValue([]);
    api.getAppointmentsList.mockResolvedValue([]);
  });

  afterEach(() => {
    mounted?.unmount();
    mounted = undefined;
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    document.body.innerHTML = "";
    document.body.removeAttribute("style");
    localStorage.clear();
  });

  async function mountRecords() {
    const host = document.createElement("div");
    document.body.appendChild(host);
    mounted = createApp(MedicalRecords);
    mounted.use(ElementPlus);
    mounted.mount(host);
    await settle();
    return host;
  }

  it("编辑可写病历时，缺失的四个必填项显示对应行内错误且不发送更新请求", async () => {
    api.getMedicalRecordByIdentityNumber.mockResolvedValue({
      ...editableRecord,
      patientName: "",
      doctorName: "",
      hospitalName: "",
      department: "",
    });
    const host = await mountRecords();
    buttonNamed(host, "编辑").click();
    await settle();
    buttonNamed(document.body, "保存").click();
    await settle();

    expect(dialogErrorMessages()).toEqual(["请输入患者姓名", "请输入医院名称", "请输入科室", "请输入医生姓名"]);
    expect(api.updateMedicalRecord).not.toHaveBeenCalled();
    expect(api.createMedicalRecord).not.toHaveBeenCalled();
  });

  it("新建病历缺少患者、医院和科室时显示行内错误，不进入预约警告或保存请求", async () => {
    api.getMedicalRecordList.mockResolvedValue([]);
    const host = await mountRecords();
    buttonNamed(host, "填写病历").click();
    await settle();
    await settle();
    buttonNamed(document.body, "保存").click();
    await settle();

    expect(dialogErrorMessages()).toEqual(["请输入患者姓名", "请输入医院名称", "请输入科室"]);
    expect(api.createMedicalRecord).not.toHaveBeenCalled();
    expect(document.body.textContent).toContain("请填写完整病历信息并确保格式正确");
    expect(document.body.textContent).not.toContain("请先选择要关联的就诊预约");
  });

  it("必填项完整时沿用原更新参数和诊断归一化，成功后刷新列表并关闭弹窗", async () => {
    vi.spyOn(Date, "now").mockReturnValue(NOW);
    api.updateMedicalRecord.mockResolvedValue({ code: 200, msg: "ok" });
    api.getMedicalRecordByIdentityNumber.mockResolvedValue({
      ...editableRecord,
      diagnoses: [{ diagnosisName: " 急性上呼吸道感染 ", diagnosisCode: " J06.9 ", primary: true }],
    });
    const host = await mountRecords();
    buttonNamed(host, "编辑").click();
    await settle();
    buttonNamed(document.body, "保存").click();
    await settle();
    await settle();

    expect(api.updateMedicalRecord).toHaveBeenCalledExactlyOnceWith(
      editableRecord.recordId,
      editableRecord.hospitalName,
      editableRecord.department,
      editableRecord.registrationInfo,
      editableRecord.pastMedicalHistory,
      editableRecord.currentMedicalHistory,
      NOW,
      [{ diagnosisName: "急性上呼吸道感染", diagnosisCode: "J06.9", primary: true }]
    );
    expect(api.getMedicalRecordList).toHaveBeenCalledTimes(2);
    expect(document.body.textContent).toContain("病历详情保存成功");
    expect(dialogErrorMessages()).toEqual([]);
  });
});
