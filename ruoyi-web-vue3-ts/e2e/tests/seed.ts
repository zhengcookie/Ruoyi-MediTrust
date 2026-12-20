import { request as playwrightRequest, type APIRequestContext } from "@playwright/test";

const API = "/dev-api";
const BASE_URL = process.env.E2E_BASE_URL || "http://localhost:5173";
const PASSWORD = process.env.E2E_PASSWORD || "Test123456";
const DOCTOR_NAME = process.env.E2E_DOCTOR_NAME || "testdoc";
const PATIENT_NAME = process.env.E2E_PATIENT_NAME || "zheng";

type Json = Record<string, any>;

async function login(api: APIRequestContext, userName: string, userType: 1 | 2) {
  const res = await api.post(API + "/login?userName=" + userName + "&userType=" + userType + "&password=" + encodeURIComponent(PASSWORD));
  const body = await res.json();
  if (body.code !== 200 || !body.token) {
    throw new Error("登录失败: " + JSON.stringify(body));
  }
  return body.token as string;
}

async function get(api: APIRequestContext, token: string, url: string): Promise<Json> {
  const res = await api.get(API + url, { headers: { Authorization: "Bearer " + token } });
  if (!res.ok()) {
    throw new Error(url + " 失败: HTTP " + res.status() + " " + (await res.text()));
  }
  return (await res.json()) as Json;
}

/** 列表类接口直接返回数组；若被包装成 {code,data} 也兼容。 */
function asList(payload: Json): Json[] {
  if (Array.isArray(payload)) return payload;
  if (payload && Array.isArray(payload.data)) return payload.data;
  if (payload && Array.isArray(payload.rows)) return payload.rows;
  if (payload && payload.code !== undefined && payload.code !== 200) {
    throw new Error("列表接口返回失败: " + JSON.stringify(payload));
  }
  return [];
}

async function post(api: APIRequestContext, token: string, url: string, data?: unknown) {
  const res = await api.post(API + url, {
    headers: { Authorization: "Bearer " + token },
    data,
  });
  const body = await res.json();
  if (body.code !== 200) {
    throw new Error(url + " 失败: " + JSON.stringify(body));
  }
  return body;
}

/**
 * 解析挂号需要的三个稳定 ID。
 *
 * 2026-12 起 /createAppointment 只认稳定 ID：医生取 /getAllDoctorsName 的 doctorId
 * （= info.id），医院/科室取启用中的字典项；只传姓名会被后端拒绝（「预约必须选择医生」
 * 「科室不存在或已停用」），所以这里先查再用 ID 挂号。
 */
async function resolveAppointmentTargets(api: APIRequestContext, token: string, doctorName: string) {
  const doctors = asList(await get(api, token, "/getAllDoctorsName"));
  const doctor = doctors.find((d) => d.doctorName === doctorName) || doctors[0];
  if (!doctor || doctor.doctorId == null) {
    throw new Error("找不到医生 " + doctorName + "，/getAllDoctorsName 返回: " + JSON.stringify(doctors));
  }

  const hospitals = asList(await get(api, token, "/hospitals"));
  const hospital = hospitals.find((h) => h.status === undefined || h.status === "0") || hospitals[0];
  if (!hospital || hospital.hospitalId == null) {
    throw new Error("找不到可用医院，/hospitals 返回: " + JSON.stringify(hospitals));
  }

  const departments = asList(await get(api, token, "/departments?hospitalId=" + hospital.hospitalId));
  const department = departments.find((d) => d.status === undefined || d.status === "0") || departments[0];
  if (!department || department.departmentId == null) {
    throw new Error("医院 " + hospital.hospitalId + " 下没有可用科室，/departments 返回: " + JSON.stringify(departments));
  }

  return {
    doctorId: doctor.doctorId as number,
    doctorName: doctor.doctorName as string,
    hospitalId: hospital.hospitalId as number,
    hospitalName: hospital.hospitalName as string,
    departmentId: department.departmentId as number,
    department: department.departmentName as string,
  };
}

/**
 * 通过接口准备一条「已完成、未签署」的病历：
 * 患者挂号 -> 医生写病历 -> 医生完成病历。
 * 签署/上链/验真这三步留给浏览器里的界面操作，那才是这次要验证的行为。
 */
export async function seedCompletedRecord(): Promise<number> {
  const api = await playwrightRequest.newContext({ baseURL: BASE_URL });
  try {
    const patientToken = await login(api, PATIENT_NAME, 1);
    const targets = await resolveAppointmentTargets(api, patientToken, DOCTOR_NAME);
    const appointment = await post(api, patientToken, "/createAppointment", {
      ...targets,
      remark: "e2e 自动准备",
      createdAt: Date.now(),
    });

    const doctorToken = await login(api, DOCTOR_NAME, 2);
    const record = await post(api, doctorToken, "/createMedicalRecord", {
      appointmentId: appointment.appointmentId,
      registrationInfo: "门诊",
      pastMedicalHistory: "无",
      currentMedicalHistory: "咳嗽三天，无发热",
      // 完成/签署要求至少 1 条诊断且恰好 1 条主要诊断（#85 outpatient-v1），
      // 少了这一段 completeMedicalRecord 会返回「完成/签署前至少填写 1 条诊断」。
      diagnoses: [{ diagnosisName: "急性上呼吸道感染", diagnosisCode: "J06.9", primary: true }],
      templateVersion: "outpatient-v1",
    });
    await post(api, doctorToken, "/completeMedicalRecord?recordId=" + record.recordId);
    return record.recordId as number;
  } finally {
    await api.dispose();
  }
}

/** 准备一条已经签署并上链存证的病历，用来验证「别人能验真」。 */
export async function seedEvidencedRecord(): Promise<number> {
  const recordId = await seedCompletedRecord();
  const api = await playwrightRequest.newContext({ baseURL: BASE_URL });
  try {
    const doctorToken = await login(api, DOCTOR_NAME, 2);
    await post(api, doctorToken, "/signMedicalRecord?recordId=" + recordId);
    await post(api, doctorToken, "/evidenceMedicalRecord?recordId=" + recordId);
    return recordId;
  } finally {
    await api.dispose();
  }
}
